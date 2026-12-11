# Day 90: Design a Bounded Ring Buffer like the LMAX Disruptor (the piece behind LMAX's exchange, Log4j 2's async loggers, and many low-latency pipelines: a fixed array of slots used over and over, a producer that **claims** sequence numbers and **publishes** them, consumers that each keep their own sequence and take **batches** of everything published, and a **gate** so the producer never laps the slowest consumer; on this box, publishing one event at a time moved 8.9–15.1 million events a second, about what `ArrayBlockingQueue` did (7.7–9.6), and publishing 64 at a time moved 385.2–432.4 million)

**Goal:**
- Design a **bounded single-producer ring buffer** with a **consumer graph**: `tryNext(n)` claims n slots or refuses, `set` writes a slot, `publish` makes it visible; each consumer asks for a batch (`begin`) and finishes it (`end`); a consumer can wait for other consumers (a chain, or a diamond like *journal* and *replicate* before *business logic*); `remainingCapacity` says how much room is left.
- Get the details right:
  - **Sequences, not indexes:** every event has a sequence number that only grows; its slot is `sequence & (size − 1)`, so the size must be a power of two.
  - **The gate:** sequence `s` reuses the slot of `s − size`, so the producer may claim `s` only when every consumer at the end of the graph has finished `s − size`.
  - **Claim, write, publish:** a claimed slot is invisible until it is published, so a consumer never reads a half-written event.
  - **Batches:** a consumer takes everything from its last sequence + 1 up to what is available (the cursor, or its upstream consumers' sequences), and marks the batch done only after handling it.
- Know what interviewers probe: why a ring and not a queue of nodes, why powers of two, what the gate is, why a single producer needs no CAS, how a consumer graph replaces several queues, batching, wait strategies (spin, yield, block), false sharing and padding, and when an `ArrayBlockingQueue` is simply enough.
- Ready for: "Design a bounded buffer between a producer and consumers", "How does the LMAX Disruptor work?", "Design an async logger", "Pass events from one thread to three stages without three queues", "Why is my queue the bottleneck?".

**Run:** `javac RingLab.java && java RingLab` on JDK 21 (about 1.5 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and two runs with real threads). The timed part uses the lab's classes: `javac RingLab.java RingTimed.java && java RingTimed` (about 35 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. I did not use the real Disruptor library; what I say about it, LMAX and Log4j 2 is as I know it.
- `RingLab` printed the same output on 6 runs (md5 `5cfc60a5`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **The model** knows nothing about slots, masks or wrapping: it keeps every written value in a map by sequence, the producer's claimed and published sequences, and each consumer's sequence and open batch. The producer may claim n more if `claimed + n − size` is at most the slowest consumer's sequence. A batch is everything from the consumer's sequence + 1 up to the published sequence, lowered to each upstream consumer's sequence. Handling a batch returns the values written at those sequences.
  - **Each random run** builds a ring of 2, 4 or 8 slots (and in about 1 run in 20 asks for 6, which must be refused) with one of four consumer shapes (one consumer, two independent, a chain of three, a diamond), then does 60 random operations: claim 1 to 3, write the next claimed slot, publish what is written, ask for the remaining capacity, start or finish a batch of a random consumer. Ring and model must agree on every answer. Small rings make the producer catch up with the consumers all the time, which is where the bugs live.
  - 2,000 runs tried 7,090 claims and 5,664 publishes and handled 12,488 events; 100 runs asked for 6 slots and were refused.
- **The thread runs** push 1,000,000 events through a diamond (journal and replicate in parallel, then business logic) with 1,024 slots and with 8 slots; each consumer checks that it saw every value in order. They print only those checks, so the output stays the same on every run.
- `RingTimed` checks the sum of everything the consumer received before it prints a row. Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **One producer.** Several producers need a CAS to claim and a per-slot "published" flag (section 11).
  - **The values are `long`s** in a `long[]`; the real Disruptor preallocates one event object per slot and lets the producer fill it in.
  - **The tested `Ring` is single-threaded** (operations interleaved by the random runs); the threaded `ConcRing` shares the same rules but is checked only by the thread runs and the sums.
- **Things I changed after a run:**
  - **Test 4 had a broken line** in the first run (a leftover `same(...).equals(...)` that threw a `NullPointerException`). It failed on its own, and it also added one failed test to every planted bug's count. I replaced the line with the plain check; the counts below are from after the fix.
  - **The "power of two" bug failed 0 random runs,** because every random run used 2, 4 or 8 slots. About 1 run in 20 now asks for 6, which the real design must refuse; that bug now fails 100 runs.
  - **The first threaded ring** kept each sequence in its own `AtomicLong` and re-read the consumers' sequences on every publish; it moved 9.5 million events a second. I added a tuned mode (the producer caches the gate and the sequences sit 128 bytes apart in an `AtomicLongArray`) and batch publishing. **The tuned mode was not faster:** 8.9–15.1 against 11.9–24.9 for the naive mode over the 7 runs (section 10 says why, as far as I can tell). I kept both rows.
- **What the runs showed:**
  - **One event at a time:** the naive ring 11.9–24.9 million events a second, tuned 8.9–15.1, tuned with 64 slots 8.6–17.0; `ArrayBlockingQueue` 7.7–9.6 (with reused `Long`s 7.5–9.4); `LinkedBlockingQueue` 3.2–15.2; `ConcurrentLinkedQueue` 9.4–15.1. The consumer's mean batch was only 2.1–3.2 events: it was always waiting for the producer.
  - **64 events per publish:** 385.2–432.4 million a second, with a mean consumer batch of 371.1–510.8 events.
- It builds on Day 5 (concurrency: visibility and happens-before), Day 9 (pub-sub), Day 52 (thread pool executor) and backend Day 86 (`LongAdder` and false sharing).

---

## 1. Words you need today
> **In one line:** slot, sequence, cursor, claim, publish, consumer sequence, gate, wrap point, batch, consumer graph, wait strategy, false sharing.
>
> **Picture:** a circular conveyor belt with numbered trays; the cook puts dishes on trays in number order, each waiter remembers the last tray number they served, and the cook may not reuse a tray until the slowest waiter has taken its dish.

- **Slot:** one cell of the fixed array. **Size:** the number of slots, a power of two.
- **Sequence:** the number of an event, starting at 0 and only growing; event `s` lives in slot `s & (size − 1)`.
- **Cursor:** the highest published sequence; consumers may read up to it.
- **Claim:** the producer reserves the next n sequences (`tryNext(n)`); it then writes their slots.
- **Publish:** move the cursor so the written slots become visible.
- **Consumer sequence:** the highest sequence this consumer has finished; −1 at the start.
- **Gate (gating sequence):** the slowest of the consumers that nobody else waits for; the producer may not claim past `gate + size`.
- **Wrap point:** `next − size`, the sequence whose slot `next` will reuse.
- **Batch:** all events from a consumer's sequence + 1 up to what is available, handled in one go.
- **Consumer graph:** who waits for whom: a chain (journal → business), or a diamond (journal and replicate → business). A consumer's "available" is the cursor lowered to its upstream consumers' sequences.
- **Wait strategy:** what a thread does while it waits: spin (`Thread.onSpinWait()`), yield, park, or block on a lock and condition.
- **False sharing:** two threads writing different variables that sit on the same 64-byte cache line, so the line bounces between cores.

## 2. Requirements
> **In one line:** a fixed-size buffer from one producer to a graph of consumers that never loses, repeats, reorders or overwrites an event, and never shows a half-written one.
>
> **Picture:** the conveyor belt's rules.

- **Functional:** `new Ring(size)` refuses a size that isn't a power of two; `consumer(name, upstream...)`; `tryNext(n)`, `set(seq, value)`, `publish(seq)`, `remainingCapacity()`; `begin(consumer)` and `end(consumer)`.
- **Guarantees:**
  - **Bounded:** exactly `size` events can be outstanding; the next claim is refused until a consumer frees a slot (test 1).
  - **In order, right values, across wraps** (test 2).
  - **The slowest consumer gates the producer,** not the first or the fastest (test 3).
  - **A dependent consumer sees only what its upstream finished** (test 4), with all upstreams in a diamond (test 12).
  - **Batches take everything available** (test 5).
  - **A claim of n is all or nothing** (test 6).
  - **Unpublished slots are invisible** (test 7).
  - **Remaining capacity counts claimed slots** (test 8).
  - **A slot in a batch being handled is not reused until the batch ends** (test 9).
  - **Sequence 0 is delivered** (test 10); **a size of 6 is refused** (test 11).
- **Not required today:** several producers, blocking `next()` (the lab's producer spins or gets −1), event objects, timeouts, dynamic consumers.

## 3. Entities and responsibilities
> **In one line:** the ring, its consumers, a model, the test machinery, and a threaded ring for the real runs.
>
> **Picture:** the belt, the waiters' notebooks, an inspector with a ledger, and the real kitchen.

- **`Ring`:** `slots`, `size`, `mask`, `claimed`, `cursor`, the list of consumers; `tryNext`, `set`, `publish`, `remainingCapacity`, `begin`, `end`, and `gate()` (the slowest consumer).
- **`Consumer`:** `name`, `upstream` (the consumers it waits for), `seq`, and the open batch (`from`, `to`, `busy`).
- **`Model`:** the reference that knows nothing about slots (the header above).
- **`ConcRing`:** the threaded version: slots in a `long[]`, the cursor and consumer sequences in a padded `AtomicLongArray`, `publish`, `publishBatch`, `available`; only the consumers at the ends of the graph gate the producer.
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model), `threads(n, size)`.

## 4. The flow
> **In one line:** claim, write, publish; each consumer computes what is available, takes it all as a batch, handles it, then moves its sequence; the producer checks the gate before every claim.
>
> **Picture:** the cook checks the slowest waiter's notebook, fills trays, rings the bell; each waiter serves every new tray, then writes the last number down.

1. **Claim:** `next = claimed + n`; `wrap = next − size`. If `wrap > gate()`, the slowest consumer hasn't finished the event whose slot `next` would reuse: return −1 (the threaded producer spins and retries). Otherwise `claimed = next`.
2. **Write:** `slots[s & mask] = value` for each claimed `s`.
3. **Publish:** `cursor = s`. In the threaded ring this is a release store, so the writes before it are visible to any thread that reads the cursor.
4. **Begin a batch:** `available = cursor`, lowered to each upstream consumer's `seq`. If `available ≥ seq + 1`, the batch is `seq + 1 .. available`.
5. **End a batch:** read and handle every slot in the batch, then `seq = to`. Only now may the producer reuse those slots.
6. **Remaining capacity:** `size − (claimed − gate())`.

## 5. APIs
> **In one line:** a constructor, a consumer registration, four producer calls and two consumer calls.
>
> **Picture:** the cook's three moves and the waiters' two.

- `Ring(int size)`: `IllegalArgumentException` unless size is a power of two.
- `Consumer consumer(String name, Consumer... upstream)`: register before producing.
- `long tryNext(int n)`: the highest claimed sequence, or −1; `IllegalArgumentException` unless 1 ≤ n ≤ size.
- `void set(long seq, long value)`, `void publish(long seq)`: `IllegalStateException` for a sequence that wasn't claimed.
- `long remainingCapacity()`.
- `long[] begin(Consumer c)` returns `{from, to}` or `{}`; `List<Long> end(Consumer c)` returns the batch's values; a second `begin` before `end` throws.
- **The real Disruptor's shape, as I know it:** `ringBuffer.next()` (blocks), `ringBuffer.get(seq)` returns the preallocated event to fill in, `ringBuffer.publish(seq)`; consumers are `EventHandler`s whose `onEvent(event, sequence, endOfBatch)` is called by a `BatchEventProcessor`; graphs are built with `disruptor.handleEventsWith(a, b).then(c)`.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the conveyor belt's rule card.

1. **The wrap check is `next − size > gate`, exactly.** Allowing one more slot lets the producer overwrite the oldest event the slowest consumer hasn't read (4 tests, 599 runs).
2. **The gate is the slowest consumer, not the first one registered.** Gating on the first lets a fast journaler drag the producer over a slow consumer's unread events (1 test, 1,129 runs).
3. **The mask is `size − 1`.** Masking with `size` gives slot 0 or `size`, which is out of bounds (6 tests, 1,708 runs).
4. **The cursor moves at publish, after the write.** Moving it at claim time shows consumers slots that haven't been written yet (1 test, 1,894 runs).
5. **A dependent consumer waits for its upstream, not just for the cursor.** Otherwise business logic runs on events that the journaler hasn't made durable yet (2 tests, 945 runs).
6. **A batch is everything available.** Stopping one short never delivers the last event until another arrives, and never delivers it at all at the end of a stream (8 tests, 1,894 runs).
7. **A batch is marked done after it is handled.** Marking it at the start tells the producer the slots are free while the consumer is still reading them (1 test, 1,478 runs).
8. **A claim of n checks room for all n.** Checking for one slot lets a claim of 3 overwrite unread events (1 test, 451 runs).
9. **Full means `wrap > gate`, not `≥`.** Counting full one slot early wastes a slot and, with a size of 2, halves the buffer (4 tests, 936 runs).
10. **Consumers start at −1.** Starting at 0 skips event 0 and lets the producer overwrite it (10 tests, 1,900 runs).
11. **Remaining capacity counts claimed slots.** Counting only published ones promises room that a pending claim already took (1 test, 1,887 runs).
12. **The size must be a power of two.** With 6 slots, `s & 5` maps sequences onto 4 of the 6 slots, some twice (1 test, 100 runs).

**Where a ring buffer loses, by design:** it holds `size` slots whether or not they are used; the producer must wait (or drop) when the slowest consumer falls behind, so one slow consumer slows everyone; a consumer that spins burns a CPU core while idle; and with a single producer you need either one producing thread or a CAS-based claim (section 11). For most applications an `ArrayBlockingQueue` is simpler and, one event at a time, about as fast (section 10).

## 7. The full program
> **In one line:** the ring, the model, the tests, the random runs and the threaded runs, in one file.
>
> **Picture:** the belt, the inspector's ledger and a real dinner service.

```java
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class RingLab {                                                          // Day 90: a bounded ring buffer like the LMAX Disruptor: sequences, claim and publish, gating, consumer graphs, batches
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String WRAP1 = "the wrap check allows one slot too many", FIRST = "the producer is gated by the first consumer only",
        MASK = "the slot index is masked with the size, not size - 1", PUBCLAIM = "the cursor moves at claim time, before the write",
        UPCUR = "a dependent consumer waits for the cursor, not its upstream", SHORT = "a batch stops one short of what is available",
        EARLY_DONE = "a consumer marks a batch done when it starts it", CLAIM1 = "a claim of n checks room for one slot only",
        FULL_EARLY = "the buffer counts as full one slot early", START0 = "consumers start at sequence 0 instead of -1",
        REM = "remainingCapacity ignores claimed but unpublished slots", POW2 = "a size that isn't a power of two is accepted";
    static final String[] MUTANTS = {WRAP1, FIRST, MASK, PUBCLAIM, UPCUR, SHORT, EARLY_DONE, CLAIM1, FULL_EARLY, START0, REM, POW2};

    static final class Consumer {                                               // a consumer's sequence: the highest event it has finished
        final String name; final Consumer[] upstream; long seq = -1; long from, to; boolean busy;
        Consumer(String name, Consumer[] upstream) { this.name = name; this.upstream = upstream; }
    }
    /** single producer: tryNext claims, set writes, publish makes visible; consumers take batches with begin and finish them with end */
    static final class Ring {
        final long[] slots; final int size, mask; long claimed = -1, cursor = -1; final List<Consumer> consumers = new ArrayList<>();
        Ring(int size) {
            if (!bug(POW2) && (size < 1 || Integer.bitCount(size) != 1)) throw new IllegalArgumentException("size must be a power of two: " + size);
            this.size = size; slots = new long[size]; mask = bug(MASK) ? size : size - 1;
        }
        Consumer consumer(String name, Consumer... upstream) { Consumer c = new Consumer(name, upstream); if (bug(START0)) c.seq = 0; consumers.add(c); return c; }
        long gate() {                                                           // the slowest consumer; with none, nothing holds the producer back
            if (bug(FIRST) && !consumers.isEmpty()) return consumers.get(0).seq;
            long m = claimed; for (Consumer c : consumers) m = Math.min(m, c.seq); return m;
        }
        long tryNext(int n) {                                                   // claim n slots: the highest claimed sequence, or -1 if the slowest consumer is too close
            if (n < 1 || n > size) throw new IllegalArgumentException("n must be 1.." + size);
            long next = claimed + n, wrap = (bug(CLAIM1) ? claimed + 1 : next) - size;   // slot `next` reuses the slot of sequence next - size
            long g = gate();
            boolean full = bug(WRAP1) ? wrap > g + 1 : bug(FULL_EARLY) ? wrap >= g : wrap > g;
            if (full) return -1;
            claimed = next; if (bug(PUBCLAIM)) cursor = next;
            return next;
        }
        void set(long seq, long value) { if (seq > claimed) throw new IllegalStateException("not claimed: " + seq); slots[(int) (seq & mask)] = value; }
        void publish(long seq) { if (seq > claimed) throw new IllegalStateException("not claimed: " + seq); cursor = Math.max(cursor, seq); }
        long remainingCapacity() { return size - ((bug(REM) ? cursor : claimed) - gate()); }
        long[] begin(Consumer c) {                                              // the batch this consumer may handle now: {from, to}, or {} if nothing
            if (c.busy) throw new IllegalStateException(c.name + " has a batch in progress");
            long avail = cursor; if (!bug(UPCUR)) for (Consumer u : c.upstream) avail = Math.min(avail, u.seq);
            long from = c.seq + 1, to = bug(SHORT) ? avail - 1 : avail;
            if (to < from) return new long[0];
            c.from = from; c.to = to; c.busy = true; if (bug(EARLY_DONE)) c.seq = to;
            return new long[]{from, to};
        }
        List<Long> end(Consumer c) {                                            // handle the batch (read the slots now), then move the sequence: the slots may be reused after this
            if (!c.busy) throw new IllegalStateException(c.name + " has no batch");
            List<Long> got = new ArrayList<>(); for (long s = c.from; s <= c.to; s++) got.add(slots[(int) (s & mask)]);
            c.seq = c.to; c.busy = false; return got;
        }
    }
    /** the model: an unbounded list of published values, and each consumer's position in it; it knows nothing about slots or masks */
    static final class Model {
        final int size; final Map<Long, Long> written = new HashMap<>(); long claimed = -1, published = -1;
        final List<long[]> cons = new ArrayList<>(); final List<int[]> ups = new ArrayList<>();   // per consumer {seq, from, to, busy}
        Model(int size) { this.size = size; }
        void consumer(int... up) { cons.add(new long[]{-1, 0, -1, 0}); ups.add(up); }
        long slowest() { long m = claimed; for (long[] c : cons) m = Math.min(m, c[0]); return m; }
        long tryNext(int n) { if (claimed + n - size > slowest()) return -1; claimed += n; return claimed; }
        void set(long seq, long v) { written.put(seq, v); }
        void publish(long seq) { published = Math.max(published, seq); }
        long remaining() { return size - (claimed - slowest()); }
        long[] begin(int i) {
            long[] c = cons.get(i); long avail = published; for (int u : ups.get(i)) avail = Math.min(avail, cons.get(u)[0]);
            if (avail < c[0] + 1) return new long[0];
            c[1] = c[0] + 1; c[2] = avail; c[3] = 1; return new long[]{c[1], c[2]};
        }
        List<Long> end(int i) { long[] c = cons.get(i); List<Long> got = new ArrayList<>(); for (long s = c[1]; s <= c[2]; s++) got.add(written.get(s)); c[0] = c[2]; c[3] = 0; return got; }
    }

    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = "threw " + e; }
        if (err == null) passed++; else failed++;
        if (!quiet) System.out.println((err == null ? "  ok   " : "  FAIL ") + name + (err == null ? "" : ": " + err));
    }
    static String same(Object got, Object want) { return Objects.equals(String.valueOf(got), String.valueOf(want)) ? null : "got " + got + ", want " + want; }
    static long pub(Ring r, long v) { long s = r.tryNext(1); if (s < 0) return -1; r.set(s, v); r.publish(s); return s; }
    static String drain(Ring r, Consumer c) { long[] b = r.begin(c); return b.length == 0 ? "[]" : r.end(c).toString(); }
    static void suite() {
        test("1. fill exactly size slots, then full; one consumed event frees one slot", () -> { Ring r = new Ring(4); Consumer c = r.consumer("c");
            for (int i = 0; i < 4; i++) if (pub(r, i) != i) return "slot " + i + " refused";
            if (r.tryNext(1) != -1) return "a 5th claim succeeded";
            r.begin(c); r.end(c); return same(pub(r, 4), 4); });
        test("2. events come out in order, with the right values, across many wraps", () -> { Ring r = new Ring(4); Consumer c = r.consumer("c"); List<Long> all = new ArrayList<>();
            for (int i = 0; i < 10; i++) { pub(r, 100 + i); if (i % 3 == 2) { r.begin(c); all.addAll(r.end(c)); } }
            r.begin(c); all.addAll(r.end(c)); return same(all, "[100, 101, 102, 103, 104, 105, 106, 107, 108, 109]"); });
        test("3. two independent consumers: the producer waits for the slower one", () -> { Ring r = new Ring(4); Consumer fast = r.consumer("fast"), slow = r.consumer("slow");
            for (int i = 0; i < 4; i++) pub(r, i);
            r.begin(fast); r.end(fast);
            if (r.tryNext(1) != -1) return "overwrote a slot the slow consumer hasn't read";
            return same(drain(r, slow), "[0, 1, 2, 3]"); });
        test("4. a chain: the journaler goes first, business logic sees only what the journaler finished", () -> { Ring r = new Ring(8); Consumer j = r.consumer("journal"), b = r.consumer("business", j);
            for (int i = 0; i < 5; i++) pub(r, i);
            if (r.begin(b).length != 0) return "business saw events the journaler hadn't finished";
            r.begin(j); List<Long> jj = r.end(j); return same(drain(r, b), jj.toString()); });
        test("5. a batch is everything available at once", () -> { Ring r = new Ring(8); Consumer c = r.consumer("c"); for (int i = 0; i < 6; i++) pub(r, i);
            return same(Arrays.toString(r.begin(c)), "[0, 5]"); });
        test("6. a claim of 3 with room for 2 is refused, and claims nothing", () -> { Ring r = new Ring(4); Consumer c = r.consumer("c"); pub(r, 0); pub(r, 1);
            if (r.tryNext(3) != -1) return "claimed 3 with room for 2";
            return same(r.tryNext(2), 3); });
        test("7. claimed but unpublished slots are invisible", () -> { Ring r = new Ring(4); Consumer c = r.consumer("c"); long s = r.tryNext(2); r.set(s - 1, 7);
            if (r.begin(c).length != 0) return "consumer saw unpublished slots";
            r.set(s, 8); r.publish(s); return same(drain(r, c), "[7, 8]"); });
        test("8. remainingCapacity counts claimed slots, published or not", () -> { Ring r = new Ring(8); r.consumer("c"); pub(r, 1); r.tryNext(2);
            return same(r.remainingCapacity(), 5); });
        test("9. slots in a batch being handled are not reused until the batch ends", () -> { Ring r = new Ring(2); Consumer c = r.consumer("c"); pub(r, 10); pub(r, 11);
            r.begin(c); if (pub(r, 12) != -1) return "overwrote a slot being handled";
            List<Long> got = r.end(c); return same(got + " " + pub(r, 12), "[10, 11] 2"); });
        test("10. the first event (sequence 0) is delivered", () -> { Ring r = new Ring(4); Consumer c = r.consumer("c"); pub(r, 42); return same(drain(r, c), "[42]"); });
        test("11. a size that isn't a power of two is refused", () -> { try { new Ring(6); return "accepted 6"; } catch (IllegalArgumentException e) { return null; } });
        test("12. a diamond: the last consumer waits for both of its upstreams", () -> { Ring r = new Ring(8); Consumer j = r.consumer("journal"), p = r.consumer("replicate"), b = r.consumer("business", j, p);
            for (int i = 0; i < 6; i++) pub(r, i);
            r.begin(j); r.end(j); if (r.begin(b).length != 0) return "business ran before replication";
            long[] x = r.begin(p); r.end(p); return same(drain(r, b), "[0, 1, 2, 3, 4, 5]"); });
    }
    static int failsOf(String m) { BUG = m; int f0 = failed, p0 = passed; quiet = true; suite(); quiet = false; BUG = ""; int f = failed - f0; failed = f0; passed = p0; return f; }

    /** one random run: the same random operations on the ring and on the model; the first difference fails the run */
    static String run(long seed, long[] st) {
        Random rnd = new Random(seed * 0x9E3779B97F4A7C15L); int size = rnd.nextInt(20) == 0 ? 6 : 1 << (1 + rnd.nextInt(3));   // 2, 4 or 8 slots; now and then 6, which must be refused
        Ring r; try { r = new Ring(size); } catch (IllegalArgumentException e) { st[3]++; return Integer.bitCount(size) == 1 ? "ctor " + e : null; }
        if (Integer.bitCount(size) != 1) return "size " + size + " accepted";
        Model m = new Model(size); int shape = rnd.nextInt(4); List<Consumer> cs = new ArrayList<>();
        switch (shape) {                                                        // 0 one consumer, 1 two independent, 2 a chain of three, 3 a diamond
            case 0 -> { cs.add(r.consumer("a")); m.consumer(); }
            case 1 -> { cs.add(r.consumer("a")); m.consumer(); cs.add(r.consumer("b")); m.consumer(); }
            case 2 -> { cs.add(r.consumer("a")); m.consumer(); cs.add(r.consumer("b", cs.get(0))); m.consumer(0); cs.add(r.consumer("c", cs.get(1))); m.consumer(1); }
            default -> { cs.add(r.consumer("a")); m.consumer(); cs.add(r.consumer("b")); m.consumer(); cs.add(r.consumer("c", cs.get(0), cs.get(1))); m.consumer(0, 1); }
        }
        long hi = -1, written = -1, pubd = -1; StringBuilder log = new StringBuilder();
        try {
            for (int step = 0; step < 60; step++) {
                int op = rnd.nextInt(6);
                if (op == 0 && hi == pubd) { int n = 1 + rnd.nextInt(Math.min(3, size)); long a = r.tryNext(n), b = m.tryNext(n); st[0]++; if (a != b) return "tryNext(" + n + ") " + a + " vs " + b; if (a >= 0) hi = a; }
                else if (op == 1 && written < hi) { written++; long v = seed * 1000 + written; r.set(written, v); m.set(written, v); }
                else if (op == 2 && pubd < written) { pubd = written; r.publish(pubd); m.publish(pubd); st[1]++; }
                else if (op == 3) { long a = r.remainingCapacity(), b = m.remaining(); if (a != b) return "remaining " + a + " vs " + b; }
                else {
                    int i = rnd.nextInt(cs.size()); Consumer c = cs.get(i);
                    if (m.cons.get(i)[3] == 0) { String a = Arrays.toString(r.begin(c)), b = Arrays.toString(m.begin(i)); if (!a.equals(b)) return "begin " + c.name + " " + a + " vs " + b; }
                    else { String a = r.end(c).toString(), b = m.end(i).toString(); st[2] += b.split(",").length; if (!a.equals(b)) return "end " + c.name + " " + a + " vs " + b; }
                }
            }
        } catch (RuntimeException e) { return "threw " + e; }
        return null;
    }
    static int runFails(long[] st) { int f = 0; for (int sd = 1; sd <= 2_000; sd++) if (run(sd, st) != null) f++; return f; }

    /** the same ideas with real threads: sequences in padded slots of an AtomicLongArray, release stores, spin-then-yield waiting */
    static final class ConcRing {
        static final int PAD = 16;                                              // 16 longs = 128 bytes between sequences, so two threads never write the same cache line
        final long[] slots; final int mask, size; final boolean tuned; long claimed = -1, cachedGate = -1;   // claimed and cachedGate: the producer's own fields
        final AtomicLongArray seqs;                                             // index 0: the cursor; index (i + 1) * PAD: consumer i (tuned), or packed side by side (naive)
        final int[][] up; final int[] gating;                                   // gating: the consumers nobody else waits for (the ends of the graph)
        ConcRing(int size, int[][] up, boolean tuned) {
            this.size = size; mask = size - 1; slots = new long[size]; this.up = up; this.tuned = tuned;
            seqs = new AtomicLongArray((up.length + 2) * PAD); for (int i = 0; i <= up.length; i++) seqs.set(idx(i), -1);
            boolean[] isUp = new boolean[up.length]; for (int[] u : up) for (int x : u) isUp[x] = true;
            gating = java.util.stream.IntStream.range(0, up.length).filter(i -> !isUp[i]).toArray();
        }
        int idx(int k) { return tuned ? (k + 1) * PAD : k + 1; }               // k = 0 is the cursor, k = i + 1 is consumer i
        long cursor() { return seqs.get(idx(0)); }
        long seq(int i) { return seqs.get(idx(i + 1)); }
        void setSeq(int i, long v) { seqs.lazySet(idx(i + 1), v); }             // a release store
        long minGating() { long m = Long.MAX_VALUE; for (int g : gating) m = Math.min(m, seq(g)); return m; }
        void publish(long v) {                                                  // single producer: no CAS needed to claim
            long next = ++claimed, wrap = next - size; int spins = 0;
            if (!tuned || wrap > cachedGate) {                                  // tuned: read the consumers' sequences only when the cached value is no longer enough
                long g; while (wrap > (g = minGating())) if (++spins > 100) Thread.yield(); else Thread.onSpinWait();
                cachedGate = g;
            }
            slots[(int) (next & mask)] = v;
            seqs.lazySet(idx(0), next);                                         // a release store: the slot write above is visible to whoever sees this cursor
        }
        void publishBatch(long first, int n) {                                  // claim n slots at once, write them, move the cursor once (values first, first + 1, ...)
            long hi = claimed + n, wrap = hi - size; int spins = 0;
            if (!tuned || wrap > cachedGate) { long g; while (wrap > (g = minGating())) if (++spins > 100) Thread.yield(); else Thread.onSpinWait(); cachedGate = g; }
            for (long s = claimed + 1; s <= hi; s++) slots[(int) (s & mask)] = first + (s - claimed - 1);
            claimed = hi; seqs.lazySet(idx(0), hi);
        }
        long available(int i) { long a = cursor(); for (int u : up[i]) a = Math.min(a, seq(u)); return a; }
    }
    static String threads(int n, int size) throws InterruptedException {
        int[][] graph = {{}, {}, {0, 1}};                                       // journal and replicate in parallel, then business logic after both
        ConcRing r = new ConcRing(size, graph, true); long[] sums = new long[3]; boolean[] inOrder = {true, true, true}; long[] batches = new long[3];
        Thread[] ts = new Thread[3];
        for (int i = 0; i < 3; i++) { int me = i; ts[i] = new Thread(() -> {
            long next = 0; int spins = 0;
            while (next < n) {
                long avail = r.available(me);
                if (avail < next) { if (++spins > 100) Thread.yield(); else Thread.onSpinWait(); continue; }
                spins = 0; batches[me]++;
                for (long s = next; s <= avail; s++) { long v = r.slots[(int) (s & r.mask)]; if (v != s * 3 + 1) inOrder[me] = false; sums[me] += v; }
                r.setSeq(me, avail); next = avail + 1;
            } }); ts[i].start(); }
        for (int i = 0; i < n; i++) r.publish(i * 3L + 1);
        for (Thread t : ts) t.join();
        long want = 3L * n * (n - 1) / 2 + n;
        return String.format("%,d events through %d slots: journal %s, replicate %s, business %s (each must be every value, in order, sum %,d)", n, size,
            inOrder[0] && sums[0] == want ? "ok" : "WRONG", inOrder[1] && sums[1] == want ? "ok" : "WRONG", inOrder[2] && sums[2] == want ? "ok" : "WRONG", want);
    }

    public static void main(String[] a) throws Exception {
        System.out.println("tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        long[] st = new long[4]; int real = runFails(st);
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int f = failsOf(mu); if (f > 0) killed++; BUG = mu; int rf = runFails(new long[4]); BUG = "";
            System.out.printf("  %-60s killed by %d test%s | random runs: fails %,d%n", mu, f, f == 1 ? "" : "s", rf); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        System.out.printf("real design fails %d of 2,000 random runs (%,d refused a size of 6; claims tried %,d, publishes %,d, events handled %,d)%n", real, st[3], st[0], st[1], st[2]);
        System.out.println("threads: " + threads(1_000_000, 1024));
        System.out.println("threads: " + threads(1_000_000, 8));
    }
}
```

Real output (JDK 21):

```text
tests:
  ok   1. fill exactly size slots, then full; one consumed event frees one slot
  ok   2. events come out in order, with the right values, across many wraps
  ok   3. two independent consumers: the producer waits for the slower one
  ok   4. a chain: the journaler goes first, business logic sees only what the journaler finished
  ok   5. a batch is everything available at once
  ok   6. a claim of 3 with room for 2 is refused, and claims nothing
  ok   7. claimed but unpublished slots are invisible
  ok   8. remainingCapacity counts claimed slots, published or not
  ok   9. slots in a batch being handled are not reused until the batch ends
  ok   10. the first event (sequence 0) is delivered
  ok   11. a size that isn't a power of two is refused
  ok   12. a diamond: the last consumer waits for both of its upstreams
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  the wrap check allows one slot too many                      killed by 4 tests | random runs: fails 599
  the producer is gated by the first consumer only             killed by 1 test | random runs: fails 1,129
  the slot index is masked with the size, not size - 1         killed by 6 tests | random runs: fails 1,708
  the cursor moves at claim time, before the write             killed by 1 test | random runs: fails 1,894
  a dependent consumer waits for the cursor, not its upstream  killed by 2 tests | random runs: fails 945
  a batch stops one short of what is available                 killed by 8 tests | random runs: fails 1,894
  a consumer marks a batch done when it starts it              killed by 1 test | random runs: fails 1,478
  a claim of n checks room for one slot only                   killed by 1 test | random runs: fails 451
  the buffer counts as full one slot early                     killed by 4 tests | random runs: fails 936
  consumers start at sequence 0 instead of -1                  killed by 10 tests | random runs: fails 1,900
  remainingCapacity ignores claimed but unpublished slots      killed by 1 test | random runs: fails 1,887
  a size that isn't a power of two is accepted                 killed by 1 test | random runs: fails 100
  12/12 mutants killed
real design fails 0 of 2,000 random runs (100 refused a size of 6; claims tried 7,090, publishes 5,664, events handled 12,488)
threads: 1,000,000 events through 1024 slots: journal ok, replicate ok, business ok (each must be every value, in order, sum 1,499,999,500,000)
threads: 1,000,000 events through 8 slots: journal ok, replicate ok, business ok (each must be every value, in order, sum 1,499,999,500,000)
```

## 8. How the built-in pieces work inside
> **In one line:** `AtomicLongArray` with `lazySet` (a release store) and `get` (a volatile load), `Thread.onSpinWait`, `Thread.yield`, `& mask` instead of `%`, and what `ArrayBlockingQueue`, `LinkedBlockingQueue` and `ConcurrentLinkedQueue` do per element.
>
> **Picture:** the kitchen's tools, and the rival kitchens' tools.

- **`AtomicLongArray.lazySet(i, v)`:** a release store (`VarHandle.setRelease`): every write before it (the slot) becomes visible to a thread that later reads `v` with an acquire or volatile load. On x86 it is a plain store with no fence, because x86 doesn't reorder stores with earlier stores (as I know it); a volatile `set` adds a full fence. That's why the producer's publish is cheap.
- **`AtomicLongArray.get(i)`:** a volatile load; the consumer reads the cursor with it, which gives the acquire half of the pair.
- **Padding:** the sequences sit at indexes 16, 32, 48 … of one `AtomicLongArray`, 128 bytes apart, so no two threads write the same cache line (128 rather than 64 because some CPUs fetch lines in pairs). The real Disruptor pads its `Sequence` class with seven `long`s on each side, as I know it.
- **`Thread.onSpinWait()`:** a hint the JIT turns into the x86 `PAUSE` instruction: the spinning core waits a few dozen cycles and lets its hyper-thread sibling run. **`Thread.yield()`:** asks the OS scheduler to run something else; after 100 spins the lab yields, so an idle consumer doesn't hog a core forever.
- **`s & mask` instead of `s % size`:** with a power-of-two size, the low bits are the remainder; one AND instead of a division, and correct for any non-negative `long`.
- **`ArrayBlockingQueue`:** a circular `Object[]` guarded by **one** `ReentrantLock` with two `Condition`s (`notEmpty`, `notFull`); every `put` and `take` takes the lock, so producer and consumer contend for it, and a waiting thread parks and must be woken (an OS call).
- **`LinkedBlockingQueue`:** a linked list with two locks (one for `put`, one for `take`) and an `AtomicInteger` count; every `put` allocates a node.
- **`ConcurrentLinkedQueue`:** the Michael-Scott lock-free linked queue: `offer` CASes the last node's `next`, `poll` CASes the head; every element allocates a node, and it is unbounded, so a slow consumer means the heap grows.
- **`Long.valueOf(i)`:** boxes, and only −128..127 come from a cache, so every queue row allocates a `Long` per event except the "reused" row.

## 9. Dry run of four tests
> **In one line:** follow four tests through the sequences by hand.
>
> **Picture:** the tray numbers on a whiteboard.

1. **Test 1, size 4, one consumer:** claims return 0, 1, 2, 3 (each `wrap = next − 4` is −4..−1, never above the gate −1). The 5th: `next = 4`, `wrap = 0 > gate = −1`: refused. The consumer's batch is 0..3; after `end`, its `seq = 3`, so `wrap = 0 ≤ 3`: sequence 4 is granted, in slot `4 & 3 = 0`.
2. **Test 3, fast then slow:** after 4 events, the fast consumer finishes 0..3 (`seq = 3`), the slow one is still at −1. The gate is min(3, −1) = −1, so sequence 4 (`wrap = 0`) is refused. Gating on the first consumer would allow it and overwrite event 0 before the slow consumer reads it.
3. **Test 9, size 2:** events 10 and 11 fill slots 0 and 1. The consumer begins the batch 0..1 but hasn't ended it, so its `seq` is still −1: sequence 2 (`wrap = 0`) is refused. After `end` returns [10, 11], `seq = 1`, and sequence 2 is granted. Marking the batch done at `begin` would have allowed 12 to overwrite slot 0 while the consumer was reading it, and `end` would have returned [12, 11].
4. **Test 12, the diamond:** 6 events published. The journaler finishes 0..5. Business logic's available = min(cursor 5, journal 5, replicate −1) = −1: nothing yet. Replication finishes 0..5; now available = 5 and business gets the whole batch 0..5.

## 10. Concurrency and time: one producer, one consumer, timed
> **In one line:** one event at a time, every ring and queue here moved between about 3 and 25 million events a second, because each publish hands a cache line to the other core; publishing 64 at a time moved 385.2–432.4 million, because the hand-off happens once per 64 events.
>
> **Picture:** ringing the bell for every tray, against ringing it once for a whole rack.

```java
import java.util.concurrent.*;

public class RingTimed {                                                        // Day 90, timed: one producer, one consumer, 10,000,000 longs through a ring buffer and through JDK queues
    static final int N = 10_000_000;
    interface Pipe { void run(int n) throws Exception; }
    static long expect(int n) { return (long) n * (n - 1) / 2; }
    static volatile long sink;
    static Pipe ring(int size, boolean tuned) { return ring(size, tuned, 1); }
    static Pipe ring(int size, boolean tuned, int pb) {                                                // RingLab's ConcRing: one consumer, batches of whatever is available
        return n -> {
            RingLab.ConcRing r = new RingLab.ConcRing(size, new int[][]{{}}, tuned); long[] sum = {0}, batches = {0};
            Thread c = new Thread(() -> { long next = 0, s = 0, b = 0; int spins = 0;
                while (next < n) { long avail = r.available(0); if (avail < next) { if (++spins > 100) Thread.yield(); else Thread.onSpinWait(); continue; }
                    spins = 0; b++; for (long q = next; q <= avail; q++) s += r.slots[(int) (q & r.mask)]; r.setSeq(0, avail); next = avail + 1; }
                sum[0] = s; batches[0] = b; });
            c.start(); if (pb == 1) for (int i = 0; i < n; i++) r.publish(i); else for (int i = 0; i < n; i += pb) r.publishBatch(i, Math.min(pb, n - i)); c.join();
            if (sum[0] != expect(n)) throw new AssertionError("ring sum"); lastBatch = (double) n / batches[0];
        };
    }
    static double lastBatch;
    static Pipe queue(BlockingQueue<Long> q, boolean pooled) {                  // put/take; pooled: the same 1,024 Long objects reused, so no allocation per event
        return n -> {
            Long[] pool = new Long[1024]; for (int i = 0; i < 1024; i++) pool[i] = (long) i;
            long[] sum = {0};
            Thread c = new Thread(() -> { long s = 0; try { for (int i = 0; i < n; i++) s += q.take(); } catch (InterruptedException e) { return; } sum[0] = s; });
            c.start(); for (int i = 0; i < n; i++) q.put(pooled ? pool[i & 1023] : Long.valueOf(i)); c.join();
            long want = 0; if (pooled) { for (int i = 0; i < n; i++) want += i & 1023; } else want = expect(n);
            if (sum[0] != want) throw new AssertionError("queue sum");
        };
    }
    static Pipe clq() {                                                         // ConcurrentLinkedQueue: unbounded, lock-free, the consumer spins on poll
        return n -> {
            ConcurrentLinkedQueue<Long> q = new ConcurrentLinkedQueue<>(); long[] sum = {0};
            Thread c = new Thread(() -> { long s = 0; int got = 0; while (got < n) { Long v = q.poll(); if (v == null) { Thread.onSpinWait(); continue; } s += v; got++; } sum[0] = s; });
            c.start(); for (int i = 0; i < n; i++) q.offer((long) i); c.join();
            if (sum[0] != expect(n)) throw new AssertionError("clq sum");
        };
    }
    static double time(Pipe p) throws Exception {                               // warm up on 1,000,000, then the best of 3 runs of N
        p.run(1_000_000); double best = Double.MAX_VALUE;
        for (int k = 0; k < 3; k++) { long t0 = System.nanoTime(); p.run(N); best = Math.min(best, (System.nanoTime() - t0) / 1e9); }
        return N / best / 1e6;
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("%,d longs, 1 producer thread -> 1 consumer thread, best of 3 after a warm-up; million events a second%n", N);
        double r0 = time(ring(1024, false)); double b0 = lastBatch;
        double r1 = time(ring(1024, true)); double b1 = lastBatch;
        double r2 = time(ring(64, true)); double b2 = lastBatch;
        double r3 = time(ring(1024, true, 64)); double b3 = lastBatch;
        System.out.printf("  %-58s %8.1f   (mean batch %.1f events)%n", "ring, 1,024 slots, naive: re-reads gate, packed sequences", r0, b0);
        System.out.printf("  %-58s %8.1f   (mean batch %.1f events)%n", "ring, 1,024 slots, cached gate + padded sequences", r1, b1);
        System.out.printf("  %-58s %8.1f   (mean batch %.1f events)%n", "ring, 64 slots, cached gate + padded sequences", r2, b2);
        System.out.printf("  %-58s %8.1f   (mean batch %.1f events)%n", "ring, 1,024 slots, tuned, producer publishes 64 at a time", r3, b3);
        System.out.printf("  %-58s %8.1f%n", "ArrayBlockingQueue(1,024), new Long per event", time(queue(new ArrayBlockingQueue<>(1024), false)));
        System.out.printf("  %-58s %8.1f%n", "ArrayBlockingQueue(1,024), 1,024 Longs reused", time(queue(new ArrayBlockingQueue<>(1024), true)));
        System.out.printf("  %-58s %8.1f%n", "LinkedBlockingQueue(1,024), new Long per event", time(queue(new LinkedBlockingQueue<>(1024), false)));
        System.out.printf("  %-58s %8.1f%n", "ConcurrentLinkedQueue (unbounded), consumer spins", time(clq()));
    }
}
```

Real output (JDK 21):

```text
10,000,000 longs, 1 producer thread -> 1 consumer thread, best of 3 after a warm-up; million events a second
  ring, 1,024 slots, naive: re-reads gate, packed sequences      15.5   (mean batch 3.2 events)
  ring, 1,024 slots, cached gate + padded sequences              15.0   (mean batch 2.2 events)
  ring, 64 slots, cached gate + padded sequences                  8.6   (mean batch 2.1 events)
  ring, 1,024 slots, tuned, producer publishes 64 at a time     413.3   (mean batch 508.4 events)
  ArrayBlockingQueue(1,024), new Long per event                   9.2
  ArrayBlockingQueue(1,024), 1,024 Longs reused                   8.8
  LinkedBlockingQueue(1,024), new Long per event                  3.4
  ConcurrentLinkedQueue (unbounded), consumer spins              13.4
```

| 1 producer → 1 consumer, 10,000,000 longs | Million events a second (7 runs) |
|---|---|
| ring, naive (re-reads the gate on every publish, packed sequences) | 11.9–24.9 |
| ring, tuned (cached gate, sequences 128 bytes apart) | 8.9–15.1 |
| ring, tuned, 64 slots | 8.6–17.0 |
| ring, tuned, the producer publishes 64 at a time | 385.2–432.4 |
| `ArrayBlockingQueue(1,024)`, a new `Long` per event | 7.7–9.6 |
| `ArrayBlockingQueue(1,024)`, 1,024 `Long`s reused | 7.5–9.4 |
| `LinkedBlockingQueue(1,024)` | 3.2–15.2 |
| `ConcurrentLinkedQueue`, the consumer spins | 9.4–15.1 |

- **Batch publishing is the win:** 385.2–432.4 million a second, against 8.9–15.1 for one at a time. The consumer's batches grew from about 2.1–3.2 events to 371.1–510.8: it reads the cursor once and then streams through hundreds of slots in cache-friendly order.
- **One at a time, the ring was no faster than the JDK queues here.** The consumer was always caught up (batches of about 2.5), so every event costs a trip of the cursor's cache line from the producer's core to the consumer's and back, whatever the data structure. The queues pay the same trip plus a lock or a CAS; on this box that difference was lost in the noise between runs.
- **The tuned mode didn't beat the naive one:** 8.9–15.1 against 11.9–24.9. My reading, not measured: with the consumer always caught up, the producer's gate check almost never has to wait, and the consumer's sequence is written once per tiny batch either way, so caching and padding remove costs that weren't the bottleneck. They matter when several consumers write their sequences at high rates next to each other, as I understand the Disruptor's own benchmarks.
- **The numbers jump between runs** (for example `LinkedBlockingQueue` reached 3.2–15.2 in its best run): with two threads on a shared 8-CPU box, where the OS puts them (same core's hyper-threads, or far apart) changes everything. Treat single rows as rough.
- **What the real Disruptor adds that matters for latency, as I know it:** consumers that spin (`BusySpinWaitStrategy`) answer in tens of nanoseconds instead of the microseconds a parked thread needs to wake; preallocated events mean no garbage at all; and batching on the consumer side happens by itself whenever it falls behind.

## 11. Extensibility: likely follow-ups
> **In one line:** several producers, blocking and wait strategies, event objects, dropping when full, and a graph that grows.
>
> **Picture:** more cooks, sleepier waiters, and trays with fixed dishes.

- **Several producers:** claiming becomes `claimed.getAndAdd(n)` (or a CAS loop that also checks the gate); two producers may publish out of order (B finishes before A), so the cursor can't simply move. The Disruptor's multi-producer sequencer keeps an `availableBuffer` with one entry per slot holding the "lap" number, and a consumer reads only up to the highest sequence whose slots are all marked, as I know it.
- **Blocking producer:** `next()` spins with `LockSupport.parkNanos(1)` until the gate moves; or offer `tryNext` with a policy (drop, overwrite oldest for telemetry, or fail fast).
- **Wait strategies for consumers:** busy-spin (lowest latency, one core per consumer), yield, sleep, or block on a `ReentrantLock` and `Condition` that the producer signals (lowest CPU, highest latency). Make it a pluggable `WaitStrategy`.
- **Event objects:** preallocate one mutable object per slot; the producer fills it in, the consumers read it; no allocation per event. Copy anything a consumer keeps after `end`, because the slot will be reused.
- **Async logging (Log4j 2's AsyncLogger, as I know it):** application threads are the producers (multi-producer), one background thread formats and writes; when the ring is full, the policy decides between waiting and dropping.
- **Exceptions in a consumer:** an exception handler per consumer; never let it kill the thread silently, or the gate stops moving and the producer waits forever.
- **Adding consumers later:** a new consumer must start at the current cursor and be added to the gate atomically, or the producer may overwrite what it hasn't read.

## 12. Common mistakes
> **In one line:** off-by-one wrap checks, the wrong gate, publishing before writing, marking batches done too early, and modulo with a non-power-of-two.

1. **`wrap >= gate` or `wrap > gate + 1`:** a wasted slot, or an overwritten one.
2. **Gating on one consumer** instead of the slowest end of the graph.
3. **Moving the cursor before the slot is written,** or writing the cursor with a plain store across threads (no happens-before).
4. **Letting a dependent consumer read up to the cursor** instead of up to its upstream.
5. **Marking a batch done before handling it.**
6. **A claim of n that checks one slot.**
7. **Starting consumers at 0.**
8. **`% size` with any size,** or `& mask` with a size that isn't a power of two.
9. **Keeping a reference to a slot's event after `end`.**
10. **A consumer thread that dies on an exception,** freezing the gate.
11. **Expecting a ring buffer to beat a queue without batching:** measure first (section 10).

## 13. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.

- [ ] Size a power of two; mask `size − 1`.
- [ ] Wrap check `next − size > gate`, for all n slots of a claim.
- [ ] The gate is the slowest consumer at the end of the graph.
- [ ] Write, then publish with a release store; consumers read the cursor with an acquire or volatile load.
- [ ] Dependent consumers bounded by their upstreams.
- [ ] Batches marked done after handling.
- [ ] One producer, or a multi-producer claim with per-slot availability.
- [ ] Wait strategy chosen for latency against CPU.
- [ ] What happens when the ring is full: wait, drop, or overwrite.
- [ ] Sequences padded if several threads write them; events preallocated.
- [ ] Consumer exceptions handled; new consumers join at the cursor.

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **Why a ring and not a linked queue?** No allocation per event, slots reused in order (cache-friendly), and no lock between producer and consumer: each side writes only its own sequence.
2. **Why a power of two?** The slot is `sequence & (size − 1)`, one AND instead of a division, and the sequence never has to wrap.
3. **How does the producer avoid overwriting unread events?** Sequence `s` reuses the slot of `s − size`; it claims `s` only when the slowest consumer's sequence is at least `s − size`.
4. **Why doesn't a single producer need a CAS?** Only one thread writes `claimed` and the cursor; a release store on the cursor is enough to publish.
5. **How do consumers depend on each other?** A consumer's available sequence is the cursor lowered to the sequences of the consumers it waits for; only the last consumers gate the producer.
6. **What is batching and why does it help?** A consumer takes everything available at once and updates its sequence once; a producer can publish many events with one cursor write. Fewer cache-line hand-offs per event: 385.2–432.4 against 8.9–15.1 million a second here.
7. **What is false sharing?** Two threads writing different variables on one cache line; padding the sequences apart avoids it.
8. **Spin or block?** Spin for the lowest latency with a dedicated core; block (lock and condition) to save CPU when latency in microseconds is fine.
9. **What changes with several producers?** A CAS or `getAndAdd` to claim, and per-slot availability flags, because they publish out of order.
10. **When would you just use `ArrayBlockingQueue`?** Almost always, unless measurement says the queue is the bottleneck; one at a time it was as fast here.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Occasionally a consumer sees a zero or an old value."** The cursor is published before the slot is written, or with a plain store; publish after the write with a release store.
2. **"The producer is stuck forever."** A consumer thread died or is blocked, so the gate never moves; check exception handling in the consumers.
3. **"Business logic acted on an event that wasn't journaled after a crash."** It was reading up to the cursor instead of up to the journaler's sequence.
4. **"One CPU is at 100% even when nothing is happening."** A busy-spin wait strategy; use yield or blocking where latency allows.
5. **"Our new ring buffer is no faster than the old queue."** One event per publish and a consumer that is always caught up; batch on the producer side, and measure on the target machine.
6. **"Events are lost once in a while under load."** A wrap check off by one, or a claim of n that checks one slot.
7. **"After switching to 3 producers, events appear out of order or twice."** The single-producer claim was kept; use a CAS claim and per-slot availability.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 90 practice problems](day-90-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Sequence → slot `s & (size − 1)`; size a power of two.
- Claim `s` only if `s − size ≤` the slowest end consumer; all n slots of a claim.
- Write, then publish (release store); consumers read up to the cursor and their upstreams.
- Batches: take all available, mark done after handling.
- Here: one at a time 8.9–15.1 million a second (`ArrayBlockingQueue` 7.7–9.6); 64 per publish 385.2–432.4 million.
