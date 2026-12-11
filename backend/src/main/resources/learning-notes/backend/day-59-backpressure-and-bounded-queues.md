# Backend Day 59: Backpressure and Bounded Queues (what happens to a service that gets more work than it can do: a simulated 4-worker service under 0.8x to 1.5x its capacity with clients that give up after 200 ms, where an unbounded queue answered 4 requests a second in time at 1.5x while a queue of 40 that rejects the rest answered 403; Little's law checked on the simulation; a 10-second spike that kept an unbounded queue failing for 25 seconds after it ended; a real producer twice as fast as its consumer through an unbounded queue, a blocking bounded queue, a dropping one and `SubmissionPublisher`; and a hand-written `Flow.Publisher` that honours `request(n)`, against one that overflows the stack)

**Goal:**
- Know what **backpressure** is: a way for a slow consumer to slow down, or refuse, a fast producer, so that queues, memory and latency stay bounded.
- Choose between the four answers to "too much work": **buffer** (a queue), **block** the producer, **drop or reject**, or **ask for less** (demand signalling, as in Reactive Streams and `java.util.concurrent.Flow`).
- Size a queue from Little's law and the client's timeout, and know why "just make the queue bigger" makes an overloaded service worse.
- Ready for: "What is backpressure?", "Why is an unbounded queue dangerous?", "What happens to latency when you're at 100% utilisation?", "How do you shed load?", "What does `request(n)` do in reactive streams?", "Our service is slow for minutes after a spike. Why?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `Overload` is a simulation, not real threads: an event loop with seeded random arrivals and work times, so it prints the same output every run (the same md5, `8ec7a210`, on 6 runs; the pasted output is a 7th). The numbers show how the strategies behave relative to each other under this model, not what any real service would see.
- `Demand` also prints the same output every run (md5 `82702885` on 6 runs).
- `Pipeline` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - My first `Overload` had a fifth strategy "bounded 40 + deadline drop". Its numbers were identical to "bounded 40, reject" at every load, because a 40-item queue drains in about 100 ms, so no request ever waited past the 200 ms deadline: the deadline check never fired. That is worth knowing (section 3), but the row taught nothing new, so I replaced it with "bounded 200, reject", a bound larger than the timeout allows.
  - To check two claims in section 7, I ran a throwaway program once: `newFixedThreadPool`'s queue and `SubmissionPublisher`'s rounding of its buffer size.
  - `Demand`'s naive publisher overflows the stack at a depth that changes from run to run. A throwaway copy that printed the exact count overflowed after 783–810 items over 6 runs, so the program prints only "fewer than 1,000", which held every time.
- **What the runs showed:**
  - **An unbounded queue fails worst under overload:** at 1.2x capacity it answered 10 requests a second in time, and 98.1% of the work it did was for clients that had already given up. A queue of 40 that rejected the excess answered 402 a second, with no wasted work.
  - **A bound must fit the timeout:** a queue of 200 (about 500 ms of work, more than the 200 ms timeout) did as badly as no bound at 1.2x and 1.5x.
  - **Unbounded queues keep failing after the overload ends:** after a 10-second spike, the unbounded queue answered 0% of requests in time until 30 s and was back to 99% only from 35 s; the queue of 40 was back from 10 s, the moment the spike ended.
  - **Blocking, dropping and demand all bounded latency in the real pipeline:** with the unbounded queue, the median wait over one second was 227.99–249.40 ms and the p99 479.20–496.45 ms, growing for as long as the run lasted; every bounded design kept the median between 5.08 ms (a dropping queue of 100) and 6.68 ms (`SubmissionPublisher` with a buffer of 128) in every run.
  - **Demand signalling is a contract:** the hand-written publisher sent exactly what was asked, rejected `request(0)`, survived 1,000,000 nested requests with a nesting depth of 1, while a naive one overflowed a 512 KB stack in fewer than 1,000 items.
- Builds on backend [Day 20](day-20-microservices-messaging.md) (messaging), [Day 25](day-25-kafka-in-depth.md) (consumer lag), [Day 26](day-26-performance-pools-virtual-threads.md) (pools), [Day 29](day-29-resilience-patterns.md) (timeouts, bulkheads, rate limits) and [Day 52](day-52-completablefuture-async-composition.md) (async composition).

---

## 1. Simple explanation
> **In one line:** when work arrives faster than you can do it, it has to wait somewhere, be refused, or not be sent; backpressure means choosing which on purpose instead of letting a queue grow until memory or patience runs out.
>
> **Picture:** a coffee shop at rush hour: a queue out of the door (buffer), a doorman letting people in only as others leave (block), a sign saying "come back later" (reject), or customers who order only when the barista calls "next" (demand).

| Answer | What it does | Good for | Costs |
|---|---|---|---|
| Buffer (queue) | absorbs bursts | short spikes | memory, and latency of queue length ÷ throughput |
| Block the producer | the producer waits for space | pipelines inside one process | the producer's own callers wait too, so the pressure moves upstream |
| Drop or reject | refuse at once | requests with a deadline; telemetry | lost work; callers must retry or degrade |
| Demand (`request(n)`) | the consumer says how much it can take | streams between components | both sides must follow the protocol |

**The rule that explains it all:** if work arrives faster than it is done, **any** queue grows without limit. Only a bound, a drop, or a slower producer stops it.

## 2. Key definitions
> **In one line:** the words used in load and queueing discussions.
>
> **Picture:** the shop's whiteboard of terms.

- **Utilisation (ρ):** arrival rate ÷ capacity. At ρ < 1 queues come and go; at ρ ≥ 1 they grow for as long as it lasts.
- **Throughput vs goodput:** requests finished per second vs requests finished **in time** (before the client gave up). Under overload they diverge.
- **Little's law:** L = λ × W: the average number waiting equals the arrival rate times the average wait. A queue of 100 items drained at 20,000 per second means about 5 ms of waiting.
- **Load shedding:** refusing work early (a fast 503 or 429) so the work you accept finishes in time.
- **Deadline propagation:** passing the client's remaining time with the request, so a server can skip work nobody is waiting for.
- **Adaptive LIFO:** serving the newest requests first when the queue is long, because they are the ones whose clients are still waiting.
- **Metastable failure:** a system that stays failed after the trigger is gone, for example because its queue is full of requests that will all time out.
- **Reactive Streams / `java.util.concurrent.Flow`:** an interface for asynchronous streams where a `Subscriber` calls `Subscription.request(n)` to say how many items it can take, and the `Publisher` must not send more.

## 3. A service under overload (deterministic)
> **In one line:** five queueing strategies on the same simulated traffic at 0.8x, 1.0x, 1.2x and 1.5x of capacity, then a spike.
>
> **Picture:** five coffee shops with the same rush hour and the same impatient customers, each with a different rule at the door.

**The model:** 4 workers; each request takes 5 ms plus an exponential amount with mean 5 ms (mean 10 ms, so capacity is about 400 requests a second); arrivals are random (Poisson) at the given load for 60 simulated seconds; each client gives up after 200 ms. "Goodput" counts requests answered within 200 ms; "late" ones were finished after the client left; "wasted" is the share of all work done for late requests. The strategies:
- **Unbounded FIFO:** queue everything, serve in arrival order.
- **Bounded 40, reject:** if 40 are waiting, refuse the new one at once.
- **Unbounded + deadline drop:** when taking a request from the queue, skip it if its client has already given up.
- **Bounded 200, reject:** like the second, with a bigger queue.
- **Adaptive LIFO + deadline:** serve the newest first whenever more than 10 are waiting, and skip expired ones.

```java
import java.util.*;
public class Overload {                                                         // a simulated service under overload: 4 workers, clients give up after 200 ms, five queueing strategies
    static final int WORKERS = 4; static final long TIMEOUT = 200_000;          // microseconds
    record Req(long arrive, long work) {}
    static final class Result { int ok, late, rejected, dropped, maxQ; long wasted, busy, qArea, waitSum, waited; List<Long> lat = new ArrayList<>(); int[] okPerWindow, arrPerWindow; }
    // strategy: cap = queue limit (0 = unbounded), deadline = drop expired requests when dequeued, lifoAbove = serve newest first when the queue is longer than this (0 = never)
    static Result sim(List<Req> reqs, int cap, boolean deadline, int lifoAbove, long windowUs, int windows) {
        Result r = new Result(); r.okPerWindow = new int[windows]; r.arrPerWindow = new int[windows];
        PriorityQueue<long[]> done = new PriorityQueue<>(Comparator.comparingLong(x -> x[0]));   // {finish time, arrival}
        ArrayDeque<Req> q = new ArrayDeque<>(); int free = WORKERS, i = 0; long now = 0, lastT = 0;
        while (i < reqs.size() || !done.isEmpty()) {
            boolean arrival = i < reqs.size() && (done.isEmpty() || reqs.get(i).arrive() < done.peek()[0]);
            long t = arrival ? reqs.get(i).arrive() : done.peek()[0];
            r.qArea += (long) q.size() * (t - lastT); lastT = t; now = t;
            if (arrival) {
                Req x = reqs.get(i++); r.arrPerWindow[(int) Math.min(windows - 1, x.arrive() / windowUs)]++;
                if (free > 0) { free--; start(r, done, x, now); }
                else if (cap > 0 && q.size() >= cap) r.rejected++;               // fail fast: the client hears "busy" at once
                else { q.addLast(x); r.maxQ = Math.max(r.maxQ, q.size()); }
            } else {
                long[] d = done.poll(); free++;
                long resp = d[0] - d[1];
                if (resp <= TIMEOUT) { r.ok++; r.lat.add(resp); r.okPerWindow[(int) Math.min(windows - 1, d[1] / windowUs)]++; }
                else { r.late++; r.wasted += d[2]; }                            // the client had already given up: the work was wasted
                while (free > 0 && !q.isEmpty()) {
                    Req x = lifoAbove > 0 && q.size() > lifoAbove ? q.pollLast() : q.pollFirst();
                    if (deadline && now - x.arrive() > TIMEOUT) { r.dropped++; continue; }   // its client is gone: skip it, don't serve it
                    free--; start(r, done, x, now);
                }
            }
        }
        return r;
    }
    static void start(Result r, PriorityQueue<long[]> done, Req x, long now) { r.busy += x.work(); r.waitSum += now - x.arrive(); r.waited++; done.add(new long[]{now + x.work(), x.arrive(), x.work()}); }
    static List<Req> arrivals(long seed, double[] ratePerSec, long segmentUs) {     // Poisson arrivals, rate per segment; work = 5 ms + exponential(5 ms), mean 10 ms
        Random rnd = new Random(seed); List<Req> out = new ArrayList<>(); long t = 0;
        for (int s = 0; s < ratePerSec.length; s++) {
            long end = (s + 1) * segmentUs; t = Math.max(t, s * segmentUs);
            while (true) { t += (long) (-Math.log(1 - rnd.nextDouble()) * 1e6 / ratePerSec[s]); if (t >= end) break; out.add(new Req(t, 5_000 + (long) (-Math.log(1 - rnd.nextDouble()) * 5_000))); }
        }
        return out;
    }
    static long pct(List<Long> l, double p) { if (l.isEmpty()) return -1; List<Long> s = new ArrayList<>(l); Collections.sort(s); return s.get((int) Math.min(s.size() - 1, Math.floor(p * s.size()))); }
    static final String[] NAMES = {"unbounded FIFO", "bounded 40, reject", "unbounded + deadline drop", "bounded 200, reject", "adaptive LIFO + deadline"};
    static Result strategy(int k, List<Req> reqs, long win, int windows) {
        return switch (k) { case 0 -> sim(reqs, 0, false, 0, win, windows); case 1 -> sim(reqs, 40, false, 0, win, windows); case 2 -> sim(reqs, 0, true, 0, win, windows);
            case 3 -> sim(reqs, 200, false, 0, win, windows); default -> sim(reqs, 0, true, 10, win, windows); };
    }
    public static void main(String[] args) {
        System.out.println("4 workers, work 5 ms + exponential(5 ms) (mean 10 ms, so capacity is about 400 requests/s); clients give up after 200 ms; 60 simulated seconds per load");
        for (double load : new double[]{0.8, 1.0, 1.2, 1.5}) {
            List<Req> reqs = arrivals(59, new double[]{400 * load}, 60_000_000L);
            System.out.printf("load %.1fx (%,d requests):%n", load, reqs.size());
            System.out.printf("  %-27s %8s %8s %8s %8s %8s %8s %7s %7s %6s%n", "strategy", "goodput", "ok", "late", "rejected", "dropped", "wasted", "p50 ms", "p99 ms", "max q");
            for (int k = 0; k < NAMES.length; k++) {
                Result r = strategy(k, reqs, 60_000_000L, 1);
                System.out.printf("  %-27s %6.0f/s %8d %8d %8d %8d %7.1f%% %7.1f %7.1f %6d%n", NAMES[k], r.ok / 60.0, r.ok, r.late, r.rejected, r.dropped, 100.0 * r.wasted / r.busy, pct(r.lat, 0.5) / 1e3, pct(r.lat, 0.99) / 1e3, r.maxQ);
                if (k == 0 && load == 0.8) {
                    double L = (double) r.qArea / reqs.get(reqs.size() - 1).arrive(), lambda = reqs.size() / (reqs.get(reqs.size() - 1).arrive() / 1e6), W = r.waitSum / 1e6 / r.waited;
                    System.out.printf("    Little's law check: average queue length %.3f; arrival rate x average wait = %.1f/s x %.4f s = %.3f%n", L, lambda, W, lambda * W);
                }
            }
        }
        System.out.println("a spike: 10 s at 1.5x, then 50 s at 0.8x; share of each 5 s window's requests answered in time:");
        double[] rates = new double[12]; for (int s = 0; s < 12; s++) rates[s] = s < 2 ? 600 : 320;
        List<Req> spike = arrivals(60, rates, 5_000_000L);
        for (int k = 0; k < NAMES.length; k++) {
            Result r = strategy(k, spike, 5_000_000L, 12); StringBuilder sb = new StringBuilder(String.format("  %-27s", NAMES[k])); int back = -1;
            for (int w = 0; w < 12; w++) { double share = 100.0 * r.okPerWindow[w] / r.arrPerWindow[w]; sb.append(String.format(" %3.0f%%", share)); if (back < 0 && w >= 2 && share >= 99) back = w; }
            System.out.println(sb + (back < 0 ? "  (never back to 99%)" : String.format("  (back to 99%% from %d s)", back * 5)));
        }
    }
}
```

Real output (JDK 21):

```text
4 workers, work 5 ms + exponential(5 ms) (mean 10 ms, so capacity is about 400 requests/s); clients give up after 200 ms; 60 simulated seconds per load
load 0.8x (19,263 requests):
  strategy                     goodput       ok     late rejected  dropped   wasted  p50 ms  p99 ms  max q
  unbounded FIFO                 321/s    19263        0        0        0     0.0%    12.4    47.5     25
    Little's law check: average queue length 1.565; arrival rate x average wait = 321.1/s x 0.0049 s = 1.565
  bounded 40, reject             321/s    19263        0        0        0     0.0%    12.4    47.5     25
  unbounded + deadline drop      321/s    19263        0        0        0     0.0%    12.4    47.5     25
  bounded 200, reject            321/s    19263        0        0        0     0.0%    12.4    47.5     25
  adaptive LIFO + deadline       321/s    19250        1        0       12     0.0%    12.2    47.1     29
load 1.0x (24,026 requests):
  strategy                     goodput       ok     late rejected  dropped   wasted  p50 ms  p99 ms  max q
  unbounded FIFO                 221/s    13274    10752        0        0    45.2%    93.0   195.9    244
  bounded 40, reject             394/s    23659        0      367        0     0.0%    48.3   118.2     40
  unbounded + deadline drop      378/s    22655     1179        0      192     6.0%    69.9   197.9    103
  bounded 200, reject            236/s    14157     9822       47        0    41.4%    79.5   193.3    200
  adaptive LIFO + deadline       383/s    22998       26        0     1002     0.1%    15.2   133.8    107
load 1.2x (28,776 requests):
  strategy                     goodput       ok     late rejected  dropped   wasted  p50 ms  p99 ms  max q
  unbounded FIFO                  10/s      573    28203        0        0    98.1%   118.2   196.5   4690
  bounded 40, reject             402/s    24093        0     4683        0     0.0%   101.4   129.4     40
  unbounded + deadline drop      151/s     9066    15059        0     4651    68.8%   193.2   199.9    130
  bounded 200, reject             10/s      573    23688     4515        0    97.7%   118.2   196.5    200
  adaptive LIFO + deadline       400/s    23979       11        0     4786     0.1%    12.4   107.4   1011
load 1.5x (36,114 requests):
  strategy                     goodput       ok     late rejected  dropped   wasted  p50 ms  p99 ms  max q
  unbounded FIFO                   4/s      218    35896        0        0    99.4%   111.0   193.7  12027
  bounded 40, reject             403/s    24172        0    11942        0     0.0%   105.1   131.7     40
  unbounded + deadline drop       45/s     2706    21475        0    11933    91.8%   197.3   200.0    158
  bounded 200, reject              4/s      218    24030    11866        0    99.1%   111.0   193.7    200
  adaptive LIFO + deadline       402/s    24121        2        0    11991     0.0%    11.2    52.4  12025
a spike: 10 s at 1.5x, then 50 s at 0.8x; share of each 5 s window's requests answered in time:
  unbounded FIFO                8%   0%   0%   0%   0%   0%  31% 100% 100% 100% 100% 100%  (back to 99% from 35 s)
  bounded 40, reject           68%  67% 100% 100% 100% 100% 100% 100% 100% 100% 100% 100%  (back to 99% from 10 s)
  unbounded + deadline drop    15%   7%  98% 100% 100% 100% 100% 100% 100% 100% 100% 100%  (back to 99% from 15 s)
  bounded 200, reject           8%   0%  68% 100% 100% 100% 100% 100% 100% 100% 100% 100%  (back to 99% from 15 s)
  adaptive LIFO + deadline     66%  66% 100% 100% 100% 100% 100% 100% 100% 100% 100% 100%  (back to 99% from 10 s)
```

**What it shows:**
- **At 0.8x everything works.** All five strategies answered all 19,263 requests in time, with a p99 under 50 ms. The Little's law line checks the model: the time-averaged queue length (1.565) equals the arrival rate times the average wait (321.1/s × 0.0049 s = 1.565), as it must.
- **At exactly 1.0x, the unbounded queue already loses.** Random arrivals push it over capacity for stretches, the queue grows to 244, and 45.2% of the work is wasted on late requests: goodput 221/s. Rejecting beyond 40 refused only 367 of 24,026 requests (1.5%) and answered all the rest in time: 394/s.
- **Above capacity, unbounded queues collapse:** 10/s at 1.2x and 4/s at 1.5x, with 98.1% and 99.4% of the work wasted. The queue reached 4,690 and 12,027, so every new request waited far longer than 200 ms.
- **Rejecting early keeps goodput at capacity:** 402–403/s at 1.2x and 1.5x, with no wasted work, because every request it accepted could be finished in time.
- **The bound must fit the timeout.** A queue of 200 holds about 500 ms of work at 400/s, so it was as bad as no bound under sustained overload (10/s and 4/s). The bound to aim for is about timeout × throughput, here 200 ms × 400/s = 80, minus room for the work itself. That is also why "bounded 40 + deadline drop" was identical to "bounded 40, reject" in my first version: with a short enough queue, requests can't expire in it.
- **A deadline check alone isn't enough.** Skipping expired requests helped at 1.0x (378/s) but not at 1.5x (45/s): a request taken out at 190 ms still finishes after 200 ms. Check the remaining time against the expected work, or bound the queue as well.
- **Adaptive LIFO kept goodput at capacity with the best latency** (p50 11.2 ms at 1.5x), because fresh requests were served while stale ones expired and were skipped. Its queue still reached 12,025 entries, so in practice it needs a memory bound too.
- **After a spike, an unbounded queue stays broken.** Ten seconds at 1.5x left thousands of stale requests queued; at 0.8x afterwards they took until 30–35 s to drain, and during that time the unbounded queue answered 0% of new requests in time. The bounded queue of 40 and adaptive LIFO were back at 100% in the first window after the spike. This is a metastable failure: the trigger was gone, the failure wasn't.

## 4. A real producer and consumer (timed)
> **In one line:** a producer offering an item every 25 µs and a consumer that needs 50 µs per item, joined five ways, for 1 second each.
>
> **Picture:** a conveyor belt that brings parcels twice as fast as the packer can wrap them.

The producer and the consumer are separate threads that spin for their 25 µs and 50 µs (no sleeping, so timing is tight). Latency is the time from creating an item to finishing it, for items finished within the second. A warm-up run of two designs is not printed.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class Pipeline {                                                         // a producer twice as fast as its consumer, five ways to hand items over, 1 s each
    static final long PRODUCE_NS = 25_000, CONSUME_NS = 50_000, RUN_NS = 1_000_000_000L;
    static void spin(long ns) { long end = System.nanoTime() + ns; while (System.nanoTime() < end) Thread.onSpinWait(); }
    static final class Stats { long produced, dropped, maxDepth; final long[] lat = new long[100_000]; int consumed; long left; }
    static String report(String name, Stats s) {
        long[] l = Arrays.copyOf(s.lat, s.consumed); Arrays.sort(l);
        return String.format("  %-34s produced %,7d  consumed %,6d  dropped %,6d  left queued %,6d  max depth %,6d  latency p50 %,8.2f ms  p99 %,8.2f ms",
            name, s.produced, s.consumed, s.dropped, s.left, s.maxDepth, l.length == 0 ? 0 : l[l.length / 2] / 1e6, l.length == 0 ? 0 : l[(int) (l.length * 0.99)] / 1e6);
    }
    static Stats queue(BlockingQueue<Long> q, boolean block, long runNs) throws Exception {
        Stats s = new Stats(); long stop = System.nanoTime() + runNs; AtomicBoolean done = new AtomicBoolean();
        Thread c = new Thread(() -> { while (!done.get()) { Long t; try { t = q.poll(1, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { return; }
            if (t == null) continue; spin(CONSUME_NS); if (System.nanoTime() < stop && s.consumed < s.lat.length) s.lat[s.consumed++] = System.nanoTime() - t; } });
        c.start();
        while (System.nanoTime() < stop) {
            long now = System.nanoTime();
            if (block) { if (!q.offer(now, Math.max(1, stop - now), TimeUnit.NANOSECONDS)) break; s.produced++; }   // put, but give up at the end of the run
            else if (q.offer(now)) s.produced++; else { s.produced++; s.dropped++; }
            s.maxDepth = Math.max(s.maxDepth, q.size()); spin(PRODUCE_NS);
        }
        done.set(true); c.join(); s.left = q.size(); return s;
    }
    static Stats flow(boolean block, long runNs) throws Exception {
        Stats s = new Stats(); long stop = System.nanoTime() + runNs; ExecutorService ex = Executors.newSingleThreadExecutor();
        SubmissionPublisher<Long> pub = new SubmissionPublisher<>(ex, 128); AtomicBoolean done = new AtomicBoolean();
        pub.subscribe(new Flow.Subscriber<Long>() {
            Flow.Subscription sub;
            public void onSubscribe(Flow.Subscription x) { sub = x; sub.request(1); }                  // ask for one item at a time
            public void onNext(Long t) { if (done.get()) { sub.cancel(); return; } spin(CONSUME_NS); if (System.nanoTime() < stop && s.consumed < s.lat.length) s.lat[s.consumed++] = System.nanoTime() - t; sub.request(1); }
            public void onError(Throwable e) {} public void onComplete() {} });
        while (System.nanoTime() < stop) {
            long now = System.nanoTime();
            if (block) pub.submit(now);                                                                 // blocks while the subscriber's buffer is full
            else if (pub.offer(now, (sub, item) -> false) < 0) s.dropped++;                             // drop instead of waiting
            s.produced++; s.maxDepth = Math.max(s.maxDepth, pub.estimateMaximumLag()); spin(PRODUCE_NS);
        }
        s.left = pub.estimateMaximumLag(); done.set(true); pub.close(); ex.shutdown(); ex.awaitTermination(5, TimeUnit.SECONDS); return s;
    }
    public static void main(String[] args) throws Exception {
        System.out.printf("producer: one item every %d us; consumer: %d us of work per item, so it can take half; %d s per design%n", PRODUCE_NS / 1000, CONSUME_NS / 1000, RUN_NS / 1_000_000_000L);
        queue(new LinkedBlockingQueue<>(), true, 200_000_000L); flow(true, 200_000_000L);              // warm-up, not printed
        System.out.println(report("LinkedBlockingQueue (unbounded)", queue(new LinkedBlockingQueue<>(), true, RUN_NS)));
        System.out.println(report("ArrayBlockingQueue(100), put", queue(new ArrayBlockingQueue<>(100), true, RUN_NS)));
        System.out.println(report("ArrayBlockingQueue(100), offer", queue(new ArrayBlockingQueue<>(100), false, RUN_NS)));
        System.out.println(report("SubmissionPublisher(128), submit", flow(true, RUN_NS)));
        System.out.println(report("SubmissionPublisher(128), offer", flow(false, RUN_NS)));
    }
}
```

Real output (JDK 21):

```text
producer: one item every 25 us; consumer: 50 us of work per item, so it can take half; 1 s per design
  LinkedBlockingQueue (unbounded)    produced  39,053  consumed 19,563  dropped      0  left queued 19,489  max depth 19,489  latency p50   247.00 ms  p99   496.45 ms
  ArrayBlockingQueue(100), put       produced  19,410  consumed 19,308  dropped      0  left queued    100  max depth    100  latency p50     5.24 ms  p99     5.38 ms
  ArrayBlockingQueue(100), offer     produced  39,546  consumed 19,791  dropped 19,654  left queued    100  max depth    100  latency p50     5.09 ms  p99     5.16 ms
  SubmissionPublisher(128), submit   produced  19,465  consumed 19,335  dropped      0  left queued    129  max depth    129  latency p50     6.68 ms  p99     6.76 ms
  SubmissionPublisher(128), offer    produced  39,170  consumed 19,801  dropped 19,240  left queued    128  max depth    129  latency p50     6.49 ms  p99     6.53 ms
```

**What 7 runs showed:**
- **Unbounded:** the producer made 38,470–39,379 items and the consumer finished 19,502–19,800; 18,967–19,578 were still queued at the end, and the wait grew all the time: p50 227.99–249.40 ms, p99 479.20–496.45 ms. Run it for a minute and it is a minute of queue and millions of objects on the heap.
- **Blocking (`put` on a bounded queue):** the producer slowed down to the consumer's pace (19,286–19,410 made), the queue stayed at 100 and the wait at p50 5.24–5.28 ms, p99 5.35–5.59 ms. That is Little's law: 100 items × 50 µs = 5 ms.
- **Dropping (`offer` on a bounded queue):** the producer kept its pace and 19,554–19,701 items were dropped, about half, with the same short wait (p50 5.08–5.10 ms). Whether that is acceptable depends on the data: fine for metrics samples, not for payments.
- **`SubmissionPublisher.submit`** blocked like `put` (p50 6.67–6.68 ms, p99 6.72–7.21 ms; the publisher reported up to 129 items outstanding with a buffer of 128). **`offer` with a drop handler** dropped 18,510–19,388.
- **The consumer did the same work in every design** (19,184–19,805 items a second). Backpressure doesn't make anything faster; it decides who waits and what is lost.

## 5. Demand signalling with `Flow` (deterministic)
> **In one line:** a subscriber says how much it can take; the publisher must never send more, must reject nonsense requests, and must not recurse.
>
> **Picture:** the barista calls "next two", and the queue sends exactly two people, not the whole line.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.function.*;
public class Demand {                                                           // demand-driven streams: request(n), cancel, the rule for n <= 0, and why emission must not recurse
    static final class RangePublisher implements Flow.Publisher<Integer> {      // emits 0..n-1, never more than requested, without recursion
        final int n; RangePublisher(int n) { this.n = n; }
        public void subscribe(Flow.Subscriber<? super Integer> s) {
            s.onSubscribe(new Flow.Subscription() {
                long demand; int next; boolean emitting, cancelled, done;
                public void request(long k) {
                    if (cancelled || done) return;
                    if (k <= 0) { cancelled = true; s.onError(new IllegalArgumentException("non-positive request: " + k)); return; }   // Reactive Streams rule 3.9
                    demand = demand + k < 0 ? Long.MAX_VALUE : demand + k;       // add without overflowing
                    if (emitting) return;                                       // a request from inside onNext: the running loop will see the new demand
                    emitting = true;
                    while (demand > 0 && !cancelled && next < n) { demand--; s.onNext(next++); }
                    if (next == n && !cancelled && !done) { done = true; s.onComplete(); }
                    emitting = false;
                }
                public void cancel() { cancelled = true; }
            });
        }
    }
    static final class NaivePublisher implements Flow.Publisher<Integer> {      // emits straight from request(): a request inside onNext recurses
        final int n; NaivePublisher(int n) { this.n = n; }
        public void subscribe(Flow.Subscriber<? super Integer> s) {
            s.onSubscribe(new Flow.Subscription() {
                int next;
                public void request(long k) { for (long i = 0; i < k && next < n; i++) s.onNext(next++); if (next == n) s.onComplete(); }
                public void cancel() {}
            });
        }
    }
    static final class Probe implements Flow.Subscriber<Integer> {             // records what arrives; the test decides when to request more
        Flow.Subscription sub; final List<Integer> got = new ArrayList<>(); int completes, depth, maxDepth; Throwable error; final Consumer<Probe> onEach;
        Probe(Consumer<Probe> onEach) { this.onEach = onEach; }
        public void onSubscribe(Flow.Subscription x) { sub = x; }
        public void onNext(Integer v) { depth++; maxDepth = Math.max(maxDepth, depth); got.add(v); onEach.accept(this); depth--; }
        public void onError(Throwable e) { error = e; }
        public void onComplete() { completes++; }
    }
    static void line(String s) { System.out.println("  " + s); }
    public static void main(String[] args) throws Exception {
        System.out.println("a hand-written publisher of 0..n-1 that honours demand:");
        Probe a = new Probe(p -> {}); new RangePublisher(10).subscribe(a);
        a.sub.request(3); line("request(3): got " + a.got + "; nothing more arrives until the subscriber asks");
        a.sub.request(2); line("request(2): got " + a.got);
        a.sub.cancel(); a.sub.request(5); line("cancel, then request(5): still " + a.got.size() + " items, completes " + a.completes);
        Probe b = new Probe(p -> {}); new RangePublisher(10).subscribe(b); b.sub.request(0);
        line("request(0): onError " + b.error.getClass().getSimpleName() + " (\"" + b.error.getMessage() + "\"), items " + b.got.size());
        Probe c = new Probe(p -> {}); new RangePublisher(5).subscribe(c); c.sub.request(Long.MAX_VALUE); c.sub.request(Long.MAX_VALUE);
        line("request(Long.MAX_VALUE) twice: items " + c.got + ", completes " + c.completes + " (demand capped, not overflowed)");
        System.out.println("a subscriber that requests 1 more from inside every onNext, 1,000,000 items:");
        Probe d = new Probe(p -> p.sub.request(1)); new RangePublisher(1_000_000).subscribe(d); d.sub.request(1);
        line("hand-written publisher: items " + String.format("%,d", d.got.size()) + ", completes " + d.completes + ", deepest nesting of onNext " + d.maxDepth);
        Probe e = new Probe(p -> p.sub.request(1)); AtomicReference<String> naive = new AtomicReference<>();
        Thread t = new Thread(null, () -> { try { new NaivePublisher(1_000_000).subscribe(e); e.sub.request(1); naive.set("finished"); }
            catch (StackOverflowError so) { naive.set("StackOverflowError after " + (e.got.size() >= 1_000 ? "more than 1,000" : "fewer than 1,000") + " items, before item 1,000,000"); } }, "naive", 512 * 1024);
        t.start(); t.join();
        line("naive publisher (512 KB stack): " + naive.get());
        System.out.println("SubmissionPublisher with a buffer of 4, run on the calling thread, and a subscriber that asks for 2 items only:");
        AtomicInteger dropped = new AtomicInteger(); List<Long> lags = new ArrayList<>();
        Probe f = new Probe(p -> {});
        try (SubmissionPublisher<Integer> pub = new SubmissionPublisher<>(Runnable::run, 4)) {
            pub.subscribe(new Flow.Subscriber<Integer>() {
                public void onSubscribe(Flow.Subscription x) { f.onSubscribe(x); x.request(2); }
                public void onNext(Integer v) { f.onNext(v); } public void onError(Throwable x) { f.onError(x); } public void onComplete() { f.onComplete(); } });
            for (int i = 0; i < 10; i++) { int r = pub.offer(i, (sub, item) -> { dropped.incrementAndGet(); return false; }); lags.add((long) r); }
            line("delivered " + f.got + "; offer returned " + lags + "; dropped " + dropped.get() + " (a negative return is a drop)");
            line("buffer capacity reported by the publisher: " + pub.getMaxBufferCapacity());
        }
    }
}
```

Real output (JDK 21):

```text
a hand-written publisher of 0..n-1 that honours demand:
  request(3): got [0, 1, 2]; nothing more arrives until the subscriber asks
  request(2): got [0, 1, 2, 3, 4]
  cancel, then request(5): still 5 items, completes 0
  request(0): onError IllegalArgumentException ("non-positive request: 0"), items 0
  request(Long.MAX_VALUE) twice: items [0, 1, 2, 3, 4], completes 1 (demand capped, not overflowed)
a subscriber that requests 1 more from inside every onNext, 1,000,000 items:
  hand-written publisher: items 1,000,000, completes 1, deepest nesting of onNext 1
  naive publisher (512 KB stack): StackOverflowError after fewer than 1,000 items, before item 1,000,000
SubmissionPublisher with a buffer of 4, run on the calling thread, and a subscriber that asks for 2 items only:
  delivered [0, 1]; offer returned [1, 1, 1, 2, 3, 4, -1, -1, -1, -1]; dropped 4 (a negative return is a drop)
  buffer capacity reported by the publisher: 4
```

**What it shows:**
- **Exactly what was asked:** `request(3)` delivered 0, 1, 2 and then nothing until `request(2)` delivered 3 and 4. After `cancel`, a further `request(5)` delivered nothing.
- **Rule 3.9 of Reactive Streams:** a request of 0 or less must end the stream with an `IllegalArgumentException`, as I know the specification; the publisher here does that.
- **Demand adds up but must not overflow:** two `request(Long.MAX_VALUE)` calls would overflow a `long`; capping at `Long.MAX_VALUE` (which the specification treats as "unbounded") keeps it correct.
- **No recursion:** a subscriber that calls `request(1)` from inside `onNext` is normal. The hand-written publisher notices it is already emitting and lets its loop pick up the new demand, so the nesting of `onNext` never went past 1 in 1,000,000 items. The naive one calls `onNext` from `request`, `request` from `onNext`, and so on, and overflowed a 512 KB stack in fewer than 1,000 items (783–810 in a throwaway copy that printed the count).
- **`SubmissionPublisher` with a buffer of 4:** the subscriber asked for 2, got 0 and 1; items 2–5 waited in the buffer; items 6–9 were dropped by `offer`, which returned −1 for each. Its non-negative return values are an estimate of the lag (items submitted but not yet consumed), as its documentation describes.

## 6. Where this bites in a backend
> **In one line:** every unbounded buffer in a service is an overload waiting to happen.
>
> **Picture:** the hidden queues: at the door, behind the counter, in the kitchen.

- **Thread pools:** `Executors.newFixedThreadPool` uses an **unbounded** `LinkedBlockingQueue` (a throwaway check printed its remaining capacity: 2,147,483,647); under overload tasks pile up exactly as in section 3. Use a `ThreadPoolExecutor` with a bounded queue and a rejection policy (`AbortPolicy` to fail fast, or `CallerRunsPolicy` to slow the submitter: blocking by another name).
- **Web servers:** Tomcat and similar servers have an accept queue and a thread pool with limits, as I know them; requests beyond them wait in the OS's listen backlog or are refused. Know your server's numbers.
- **Client timeouts and retries:** a client that times out and **retries** turns a slow server into one with double the load (Day 29). Use retry budgets, backoff with jitter, and server-side rejection that says "don't retry now".
- **Message queues:** Kafka consumers pull, so the consumer sets the pace, and lag grows instead of memory (Day 25). But an in-process buffer between the poll loop and a worker pool can still be unbounded.
- **Async code:** `CompletableFuture` chains have no backpressure; launching 100,000 calls at once is a burst with no queue limit (Day 52). Bound concurrency with a `Semaphore`.
- **Logging and metrics:** asynchronous appenders use a queue; when it fills, they block (slowing every request) or drop (losing logs). Choose on purpose.
- **Reactive frameworks:** Project Reactor and RxJava implement Reactive Streams; operators such as `onBackpressureBuffer`, `onBackpressureDrop` and `limitRate` are the same four answers with names, as I know them.

## 7. Java built-ins used today, explained
> **In one line:** the queues, the publisher and the interfaces from the three programs.
>
> **Picture:** the shop's equipment list.

- **`LinkedBlockingQueue`:** optionally bounded; with no capacity it is bounded only by `Integer.MAX_VALUE`, which in practice means memory.
- **`ArrayBlockingQueue(n)`:** a fixed array; `put` blocks when full, `offer` returns false, `offer(e, timeout, unit)` waits up to the timeout. One lock for both ends, as I know it.
- **`ThreadPoolExecutor(core, max, keepAlive, unit, queue, handler)`:** the queue and the rejection handler are the backpressure decision.
- **`java.util.concurrent.Flow`** (Java 9+): the four Reactive Streams interfaces, `Publisher`, `Subscriber`, `Subscription` and `Processor`, with no implementation beyond `SubmissionPublisher`.
- **`SubmissionPublisher(executor, maxBufferCapacity)`:** delivers items to each subscriber on the executor, buffering up to the capacity, rounded up to a power of two (a throwaway check printed 100 → 128, 129 → 256, 5 → 8). `submit` blocks when a subscriber's buffer is full; `offer(item, onDrop)` calls the handler and returns a negative number instead; `estimateMaximumLag` reports the largest number of items submitted but not yet consumed.
- **`Semaphore(n)`:** limits concurrency: `acquire` before a call, `release` after, `tryAcquire` to reject when full.

## 8. Common mistakes
> **In one line:** the ways a queue turns a slow afternoon into an outage.
>
> **Picture:** the queue out of the shop, round the corner, and nobody still in it wants coffee.

- Using unbounded queues (or `newFixedThreadPool`) in request paths.
- Sizing a queue for "safety" without the timeout: the queue of 200 in section 3 failed exactly like no bound.
- Doing work for requests whose client has already gone (98.1% wasted work at 1.2x).
- Retrying on timeout without a budget, which multiplies load when the server is already slow.
- Blocking an event-loop or I/O thread to apply backpressure, which stops everything else on that thread too.
- Calling `onNext` directly from `request` (the stack overflow in section 5), or sending more items than requested.
- Measuring only throughput: an overloaded server can be 100% busy with 1% goodput.
- Assuming the system recovers when the spike ends (section 3's 25 extra seconds).

## 9. Every-corner checklist
> **In one line:** questions to ask about every queue and every call in a design.
>
> **Picture:** the shop manager's clipboard at opening time.

- Where are the queues? Thread pool queues, connection pool waits, socket backlogs, async buffers, message queues.
- Is each one bounded, and what happens when it is full: block, reject, drop, or call the caller back?
- Is the bound smaller than timeout × throughput?
- Does the server know the request's deadline, and does it skip expired work?
- What does a rejected client do: retry (with a budget and backoff), degrade, or show an error?
- After a spike, how long until the queue drains? Can you shed the backlog?
- For streams: does every stage honour `request(n)`, and what happens at `request(0)` and after `cancel`?
- What do you alert on: queue length, queue wait time, rejection rate and goodput, not only CPU.

## 10. Interview questions with answers
> **In one line:** short answers to the usual questions.
>
> **Picture:** flash cards.

1. **What is backpressure?** A way for a slower consumer to limit a faster producer: by blocking it, by refusing work, or by telling it how much to send.
2. **Why is an unbounded queue dangerous?** Above capacity it grows without limit; every new request waits behind all the old ones, so latency climbs past every timeout and memory runs out. Here it answered 4 requests a second in time at 1.5x load.
3. **How big should a queue be?** Small enough that a full queue still drains within the timeout: about timeout × throughput, here 200 ms × 400/s = 80, and less to leave time for the work.
4. **Block or drop?** Block inside a process when every item matters and the producer can slow down; drop or reject at the edge when requests have deadlines or the data is sampled.
5. **What is Little's law?** L = λW; with the arrival rate and a target wait it gives the queue size, and with a measured queue length it gives the wait.
6. **What happens at 100% utilisation?** With random arrivals, queues grow without bound over time; here the unbounded queue wasted 45.2% of its work at exactly 1.0x.
7. **What is load shedding?** Rejecting some requests early and cheaply so the accepted ones finish in time; it kept goodput at 402–403/s under 1.5x load.
8. **What does `request(n)` do?** It tells the publisher that the subscriber can take n more items; the publisher must not send more, and n ≤ 0 is an error.
9. **What is a metastable failure?** One that persists after its trigger is gone, such as a queue of stale requests that keeps every new request late; fix it by bounding queues, shedding the backlog and limiting retries.
10. **How do you apply backpressure across services?** Return 429 or 503 with a hint such as `Retry-After`, propagate deadlines, limit concurrency per client, and let the client back off.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"During a sale, latency went from 50 ms to 30 s and never came back until we restarted."** An unbounded queue full of requests whose clients had left (section 3); bound the queue to fit the timeout, check deadlines, shed load, and alert on queue wait.
2. **"Memory grows during traffic peaks until the pod is killed."** Look for unbounded executors and buffers in a heap histogram (Day 58); replace them with bounded queues and a rejection policy.
3. **"Clients see timeouts, but the server's logs show all requests succeeding."** The server is finishing work after the clients gave up; propagate deadlines and skip expired requests.
4. **"A downstream service is slow and our service falls over too."** Bound concurrency to it (a bulkhead), time out, fail fast when the bulkhead is full, and don't let the calls queue unbounded (Day 29).
5. **"Our Kafka consumer lags by hours."** Pulling already gives backpressure; the lag is the queue. Scale consumers up to the partition count, speed up processing, or shed low-value messages.
6. **"An asynchronous log appender made every request slow during an incident."** Its queue filled and it switched to blocking; set it to drop (and count drops) for non-critical logs.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on queues, limits and demand; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-59-practice-problems.md](day-59-practice-problems.md).

Quick revision:
- Too much work: buffer, block, drop or reject, or ask for less.
- Unbounded queues collapse goodput above capacity and stay broken after spikes.
- Queue bound ≈ timeout × throughput; bigger is not safer.
- Skip work whose client has gone; shed load early.
- L = λW: 100 items at 20,000/s is 5 ms.
- `Flow`: never send more than requested; `request(n ≤ 0)` is an error; don't recurse.
