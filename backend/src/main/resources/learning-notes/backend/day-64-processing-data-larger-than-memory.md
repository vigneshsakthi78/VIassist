# Backend Day 64: Processing Data Larger Than Memory (external merge sort: runs that fit in memory, replacement selection making them twice as long, k-way merging with a heap at about 2·log₂k comparisons a record instead of k; merge passes and fan-in, where a fan-in of 2 read and wrote every record 8 times and a fan-in of 100 twice; hash partitioning, where skew is harmless to a GROUP BY but one hot key with 262,649 rows overflowed a join's build side; top-K with a bounded heap; and, timed, a 32 MB file sorted in memory and with a 2 MB budget, and what a read buffer is worth)

**Goal:**
- Process a file, a table export or a stream that doesn't fit in the heap: sort it, group it, join it, find its top values, with memory you choose and I/O you can predict.
- Know the building blocks: **runs** (sorted chunks spilled to disk), **replacement selection**, the **k-way merge** with a heap, **fan-in** and **merge passes**, **hash partitioning** (and what skew does to it), and the **bounded heap** for top-K.
- Ready for: "Sort a 100 GB file with 1 GB of RAM", "Our batch job runs out of memory on GROUP BY. Why, and what do you change?", "How many passes does an external sort take?", "Find the 100 most frequent URLs in a 50 GB log", "Why is my file reading so slow?", "Merge 500 sorted files".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. What I say about PostgreSQL, Spark, Hadoop and `sort(1)` is as I know them; none was run today.
- `SpillMath` is deterministic (seeded random numbers, no files, no clocks): the same md5 on 6 runs (`00842d3d`), and the pasted output is a 7th. It counts runs, passes, comparisons and partition sizes; each count is checked against a formula in section 3.
- `ExtSortBench` writes, sorts and reads real files in the temp directory (deleted at the end), and checks that every output is sorted and has the input's checksum. Its ranges come from 7 runs (6 before the build plus the one pasted). The file had just been written, so its reads came from the page cache, not from the virtual disk: these times are CPU, copying and system calls, which is the usual case on a machine with free memory, but not the case of a cold 100 GB file.
- This builds on [Day 40](day-40-java-io-nio.md) (streams, buffers, files), [Day 44](day-44-batch-processing.md) (chunked batch jobs), [Day 49](day-49-probabilistic-data-structures.md) (approximate answers when even partitions are too big) and [Day 51](day-51-collections-and-streams.md) (`PriorityQueue`, `HashMap`).
- **Things I changed after a run:**
  - My first `SpillMath` labelled the heap's comparisons per record as "log₂ k" (3, 6, 9) and measured about twice that (5.87, 11.78, 17.22). A binary heap's sift-down compares two children at each level, so the label is now 2·log₂ k.
  - My first partitioning step multiplied the key by an odd constant and took it modulo 8, which spreads consecutive integer keys *perfectly*: every partition had exactly 25,000 keys, which hid the variation real hashing has. It now takes the top 3 bits of a mixed 64-bit hash. I also added the join's build side, because the first version (keys only) couldn't show the case where skew hurts.
  - My first `ExtSortBench` printed sizes with binary megabytes (30 MB and 1 MB) next to a label saying 32 MB; it now uses decimal megabytes throughout.
- **What the runs showed:**
  - **Runs:** 1,000,000 random records with room for 10,000 make 100 runs by sorting chunks; replacement selection made 51 runs averaging 19,607 (about twice the memory), a single run for sorted or nearly sorted input, and 100 for reverse-sorted input.
  - **Merging:** a heap took 5.87, 11.78 and 17.22 comparisons per record for 8, 64 and 512 runs; scanning every run's head took 7.00, 62.97 and 510.74. With 100 runs, a fan-in of 2 needs 7 passes (every record read and written 8 times), 10 needs 2, and 100 needs 1.
  - **Partitioning:** with 200,000 keys in 8 hash partitions, the biggest held at most 25,171 keys, so the GROUP BY fit in 26,000 groups at every skew. Under Zipf 1.1 the biggest partition held 448,127 rows, because one key had 262,649, which no further partitioning can split, and a join's 300,000-row build side didn't fit.
  - **Top-K:** keeping the top 100 of 1,000,000 values in a heap of 100 replaced its minimum 919 times (the expectation is K·ln(N/K) ≈ 921).
  - **Timed:** sorting 32 MB in memory took 537–589 ms; with a 2 MB budget and a fan-in of 16 (1 pass), 802–896 ms; fan-in 4 (2 passes), 1,050–1,214 ms; fan-in 2 (4 passes), 1,433–1,560 ms. Reading 1,000,000 longs without a buffer took 295–380 ms, against 21–30 ms with an 8 KB buffer.

---

## 1. Simple explanation
> **In one line:** sort or group pieces that fit in memory, write them to disk, then combine them in one streaming pass, or as few as possible.
>
> **Picture:** sorting a library's index cards on a small desk: sort one desk-full at a time into piles, then merge the piles by always taking the smallest top card.

A service gets a 40 GB CSV to deduplicate and sort, a nightly job must GROUP BY customer over 2 billion rows, or a report needs the 100 busiest URLs from a week of logs. Loading everything into a `List` throws `OutOfMemoryError` or spends minutes in garbage collection. The fix is old and reliable: work on memory-sized chunks, spill intermediate results to disk in an order that makes the final pass a sequential stream, and count the passes, because every pass reads and writes everything again.

## 2. Key definitions
> **In one line:** the words of out-of-core processing.
>
> **Picture:** the desk, the piles and the cards.

- **Run:** a sorted sequence spilled to disk. **Run generation:** producing runs from the input.
- **Replacement selection:** keep a heap of M records; repeatedly write the smallest one at least as large as the last written, and read the next input record into its place. A record smaller than the last written must wait for the next run. On random input runs average about 2M.
- **k-way merge:** combine k sorted runs into one by repeatedly taking the smallest head, using a heap (a priority queue) of the k heads. **Fan-in:** how many runs one merge combines, limited by memory for one input buffer per run.
- **Merge pass:** one round of merges over all runs. Passes = ⌈log_F(runs)⌉; every pass reads and writes all the data.
- **Hash partitioning:** send each record to partition `hash(key) mod P`, so all records of one key land together; each partition is then processed alone in memory. **Skew:** some keys have far more records than others.
- **Build side:** in a hash join, the smaller input, loaded into a hash table; the other side streams past it (probe side).
- **Bounded heap:** a min-heap of size K holding the K largest values seen so far.
- **Page cache:** the operating system's memory copy of recently used file data; reads served from it don't touch the disk.

## 3. Runs, merges, partitions and top-K, counted
> **In one line:** each count below matches a formula you can use in an interview.
>
> **Picture:** the librarian counting cards and piles before starting.

`SpillMath` part A makes runs from 1,000,000 records with memory for 10,000. Part B counts merge passes for 100 runs at several fan-ins, then merges k runs of 2,000 records and counts comparisons. Part C splits 2,000,000 rows with 200,000 distinct keys into 8 hash partitions at three levels of Zipf skew, and checks each against two memory budgets. Part D keeps the top 100 of 1,000,000 values in a heap.

```java
import java.util.*;

public class SpillMath {                                                        // counting what external sorting and partitioning do; seeded, no files, no clocks
    // ---- A. run generation: sort memory-sized chunks, or replacement selection ----
    static int[] chunkRuns(long[] in, int M) { int runs = (in.length + M - 1) / M; return new int[]{runs, in.length / runs}; }
    static int[] replacementSelection(long[] in, int M) {                       // a heap of M records; a record smaller than the last one written waits for the next run
        PriorityQueue<long[]> h = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));   // {run, key}
        int i = 0, run = 0, runs = 0, longest = 0, len = 0; long last = Long.MIN_VALUE;
        for (; i < M && i < in.length; i++) h.add(new long[]{0, in[i]});
        while (!h.isEmpty()) {
            long[] top = h.poll();
            if (top[0] != run) { runs++; longest = Math.max(longest, len); len = 0; run = (int) top[0]; }
            last = top[1]; len++;
            if (i < in.length) { long k = in[i++]; h.add(new long[]{k >= last ? run : run + 1, k}); }
        }
        runs++; longest = Math.max(longest, len);
        return new int[]{runs, in.length / runs, longest};
    }
    // ---- B. merging k sorted runs: a heap against scanning every run's head ----
    static long[] mergeCost(int k, int per, long seed) {
        Random r = new Random(seed); long[][] runs = new long[k][per];
        for (long[] run : runs) { for (int j = 0; j < per; j++) run[j] = r.nextInt(1_000_000_000); Arrays.sort(run); }
        long[] cmp = {0};
        PriorityQueue<int[]> h = new PriorityQueue<>((a, b) -> { cmp[0]++; return Long.compare(runs[a[0]][a[1]], runs[b[0]][b[1]]); });
        for (int i = 0; i < k; i++) h.add(new int[]{i, 0});
        long prev = Long.MIN_VALUE, out = 0;
        while (!h.isEmpty()) { int[] t = h.poll(); long v = runs[t[0]][t[1]]; if (v < prev) throw new AssertionError(); prev = v; out++; if (++t[1] < per) h.add(t); }
        long scan = 0; int[] pos = new int[k]; long n = (long) k * per;              // linear scan: compare every live head
        for (long o = 0; o < n; o++) { int best = -1; for (int i = 0; i < k; i++) if (pos[i] < per) { if (best >= 0) scan++; if (best < 0 || runs[i][pos[i]] < runs[best][pos[best]]) best = i; } pos[best]++; }
        return new long[]{cmp[0], scan, out};
    }
    // ---- C. hash partitioning for GROUP BY: how big the biggest partition gets ----
    static long[] partition(long seed, int n, int distinct, double zipf, int parts) {
        Random r = new Random(seed); double[] cdf = new double[distinct]; double s = 0;
        for (int i = 0; i < distinct; i++) { s += 1 / Math.pow(i + 1, zipf); cdf[i] = s; }
        long[] rows = new long[parts]; List<HashSet<Integer>> keys = new ArrayList<>(); for (int p = 0; p < parts; p++) keys.add(new HashSet<>());
        int hottestShare = 0;
        for (int i = 0; i < n; i++) {
            double u = r.nextDouble() * s; int k = Arrays.binarySearch(cdf, u); if (k < 0) k = -k - 1; if (k >= distinct) k = distinct - 1;
            if (k == 0) hottestShare++;
            int p = (int) (((k + 1) * 0x9E3779B97F4A7C15L ^ ((k + 1) * 0x9E3779B97F4A7C15L >>> 29)) * 0xBF58476D1CE4E5B9L >>> 61); rows[p]++; keys.get(p).add(k);   // top 3 bits of a mixed 64-bit hash: 8 partitions
        }
        long maxRows = 0, maxKeys = 0; for (int p = 0; p < parts; p++) { maxRows = Math.max(maxRows, rows[p]); maxKeys = Math.max(maxKeys, keys.get(p).size()); }
        return new long[]{maxRows, maxKeys, hottestShare};
    }
    // ---- D. top-K with a min-heap of size K ----
    static long[] topK(long seed, int n, int K) {
        Random r = new Random(seed); PriorityQueue<Long> h = new PriorityQueue<>(); long repl = 0;
        for (int i = 0; i < n; i++) { long v = r.nextLong(); if (h.size() < K) h.add(v); else if (v > h.peek()) { h.poll(); h.add(v); repl++; } }
        return new long[]{repl};
    }
    public static void main(String[] a) {
        int N = 1_000_000, M = 10_000; Random r = new Random(64);
        long[] rnd = new long[N]; for (int i = 0; i < N; i++) rnd[i] = r.nextInt(1_000_000_000);
        long[] up = rnd.clone(); Arrays.sort(up); long[] down = new long[N]; for (int i = 0; i < N; i++) down[i] = up[N - 1 - i];
        long[] nearly = up.clone(); for (int i = 0; i < N / 100; i++) { int x = r.nextInt(N), y = Math.min(N - 1, x + r.nextInt(50)); long t = nearly[x]; nearly[x] = nearly[y]; nearly[y] = t; }
        System.out.println("-- A. runs from 1,000,000 records with room for 10,000 in memory --");
        int[] c = chunkRuns(rnd, M); System.out.printf("sort each chunk:          %,6d runs of %,d%n", c[0], c[1]);
        for (Object[] in : new Object[][]{{"random", rnd}, {"already sorted", up}, {"nearly sorted (1% swapped nearby)", nearly}, {"reverse sorted", down}}) {
            int[] s = replacementSelection((long[]) in[1], M);
            System.out.printf("replacement selection, %-34s %,6d runs, average %,9d, longest %,9d%n", in[0] + ":", s[0], s[1], s[2]);
        }
        System.out.println("-- B. merge passes and I/O for 1,000,000 records in 100 runs --");
        for (int F : new int[]{2, 4, 10, 100}) {
            int runs = 100, passes = 0; while (runs > 1) { runs = (runs + F - 1) / F; passes++; }
            System.out.printf("fan-in %3d: %d merge pass%s; every record is read and written %d times (run generation + passes)%n", F, passes, passes == 1 ? "" : "es", passes + 1);
        }
        System.out.println("-- B2. comparisons per record when merging k runs of 2,000 --");
        for (int k : new int[]{2, 8, 64, 512}) {
            long[] m = mergeCost(k, 2_000, 640 + k);
            System.out.printf("k = %3d: heap %5.2f comparisons per record (2·log2 k = %2.0f), scanning every head %6.2f (k - 1 = %d)%n", k, (double) m[0] / m[2], 2 * Math.log(k) / Math.log(2), (double) m[1] / m[2], k - 1);
        }
        System.out.println("-- C. 2,000,000 rows with 200,000 distinct keys split into 8 partitions by hash; memory holds 26,000 groups, or a join's build side of 300,000 rows --");
        for (double z : new double[]{0.0, 0.8, 1.1}) {
            long[] p = partition(65, 2_000_000, 200_000, z, 8);
            System.out.printf("zipf %.1f: biggest partition %,7d rows and %,6d keys; GROUP BY fits: %-3s join build side fits: %-3s the hottest key alone has %,7d rows%n", z, p[0], p[1], p[1] <= 26_000 ? "yes" : "no", p[0] <= 300_000 ? "yes" : "no", p[2]);
        }
        System.out.println("-- D. the top 100 of 1,000,000 random values with a heap of 100 --");
        long[] t = topK(66, 1_000_000, 100);
        System.out.printf("heap replacements: %,d (expected about K·ln(N/K) = %,.0f); the other %,d values cost one comparison each%n", t[0], 100 * Math.log(1_000_000 / 100.0), 1_000_000 - 100 - t[0]);
    }
}
```

Real output (JDK 21):

```text
-- A. runs from 1,000,000 records with room for 10,000 in memory --
sort each chunk:             100 runs of 10,000
replacement selection, random:                                51 runs, average    19,607, longest    20,160
replacement selection, already sorted:                         1 runs, average 1,000,000, longest 1,000,000
replacement selection, nearly sorted (1% swapped nearby):      1 runs, average 1,000,000, longest 1,000,000
replacement selection, reverse sorted:                       100 runs, average    10,000, longest    10,000
-- B. merge passes and I/O for 1,000,000 records in 100 runs --
fan-in   2: 7 merge passes; every record is read and written 8 times (run generation + passes)
fan-in   4: 4 merge passes; every record is read and written 5 times (run generation + passes)
fan-in  10: 2 merge passes; every record is read and written 3 times (run generation + passes)
fan-in 100: 1 merge pass; every record is read and written 2 times (run generation + passes)
-- B2. comparisons per record when merging k runs of 2,000 --
k =   2: heap  1.00 comparisons per record (2·log2 k =  2), scanning every head   1.00 (k - 1 = 1)
k =   8: heap  5.87 comparisons per record (2·log2 k =  6), scanning every head   7.00 (k - 1 = 7)
k =  64: heap 11.78 comparisons per record (2·log2 k = 12), scanning every head  62.97 (k - 1 = 63)
k = 512: heap 17.22 comparisons per record (2·log2 k = 18), scanning every head 510.74 (k - 1 = 511)
-- C. 2,000,000 rows with 200,000 distinct keys split into 8 partitions by hash; memory holds 26,000 groups, or a join's build side of 300,000 rows --
zipf 0.0: biggest partition 251,469 rows and 25,171 keys; GROUP BY fits: yes join build side fits: yes the hottest key alone has       7 rows
zipf 0.8: biggest partition 273,464 rows and 24,309 keys; GROUP BY fits: yes join build side fits: yes the hottest key alone has  37,769 rows
zipf 1.1: biggest partition 448,127 rows and 15,638 keys; GROUP BY fits: yes join build side fits: no  the hottest key alone has 262,649 rows
-- D. the top 100 of 1,000,000 random values with a heap of 100 --
heap replacements: 919 (expected about K·ln(N/K) = 921); the other 998,981 values cost one comparison each
```

What the numbers say:
- **Runs:** chunk-sorting gives N/M = 100 runs. Replacement selection gave 51 runs of 19,607 on random input, about 2M, the known result for random data, as I know it (Knuth's "snowplough" argument). It gave 1 run on sorted and nearly sorted input (each swapped record was within 50 positions, well inside a 10,000-record heap) and 100 runs of exactly M on reverse-sorted input, its worst case. Fewer runs can mean one pass fewer.
- **Passes:** ⌈log_F(100)⌉ = 7, 4, 2 and 1 for F = 2, 4, 10 and 100. Including run generation, every record is read and written 8, 5, 3 and 2 times. So **use the largest fan-in that memory allows**: with B bytes for each input buffer and memory M, F ≈ M / B. 1 GB of memory and 1 MB buffers merge about 1,000 runs at once, so a 1 TB sort with 1 GB of memory is one pass, as I know it.
- **Merge cost:** a heap took 5.87, 11.78 and 17.22 comparisons per record for k = 8, 64 and 512, close to 2·log₂ k (6, 12, 18); scanning every head took k − 1 (7.00, 62.97, 510.74; slightly fewer as runs empty). For k = 2 both took 1.00, so a heap is only worth it beyond a handful of runs.
- **Partitions:** a good hash put 25,171 keys at most in one partition of 8 (25,000 is the average). For a GROUP BY, memory is one entry per key, so even at Zipf 1.1, where one key had 262,649 rows, the biggest partition had only 15,638 keys and fit. For a join's build side, memory is rows, and that partition had 448,127 rows: no hash can split one key's rows, so the fix is different (section 4).
- **Top-K:** the heap's minimum was replaced 919 times against an expected K·ln(N/K) ≈ 921: the i-th value is in the top K so far with probability K/i, and summing that from K to N gives K·ln(N/K). Every other value cost one comparison with the heap's top, so top-K is O(N) in practice.

## 4. Sorting a real file with a memory budget (timed)
> **In one line:** with a 2 MB budget the external sort was slower than an in-memory one, and each extra pass added a few hundred milliseconds; an unbuffered read was over ten times slower than a buffered one.
>
> **Picture:** the librarian timed with a big desk, a small desk, and more or fewer rounds of merging.

`ExtSortBench` writes 4,000,000 random longs (32 MB) to a file. It then sorts it in memory (read all, `Arrays.sort`, write), and externally with room for 250,000 longs (2 MB, 16 runs), merging with fan-in 16, 4 and 2. It checks every output is sorted and has the input's sum, and times reading 1,000,000 longs with no buffer, an 8 KB buffer and a 64 KB buffer. It runs everything twice in one JVM and prints the second round, so the JIT and the page cache are warm.

```java
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class ExtSortBench {                                                     // timed: sorting a 32 MB file of longs in memory and with a 2 MB budget; real files, real time
    static final int N = 4_000_000, MEM = 250_000, BUF = 1 << 16;
    static DataOutputStream out(Path p) throws IOException { return new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(p), BUF)); }
    static DataInputStream in(Path p, int buf) throws IOException { InputStream s = Files.newInputStream(p); return new DataInputStream(buf > 0 ? new BufferedInputStream(s, buf) : s); }
    static long[] check(Path p, long n) throws IOException {                     // {sorted? 1 : 0, sum}
        try (DataInputStream d = in(p, BUF)) { long prev = Long.MIN_VALUE, sum = 0; boolean ok = true; for (long i = 0; i < n; i++) { long v = d.readLong(); ok &= v >= prev; prev = v; sum += v; } return new long[]{ok ? 1 : 0, sum}; }
    }
    static List<Path> makeRuns(Path src, Path dir) throws IOException {
        List<Path> runs = new ArrayList<>(); long[] buf = new long[MEM];
        try (DataInputStream d = in(src, BUF)) {
            for (int done = 0; done < N; ) {
                int k = Math.min(MEM, N - done); for (int i = 0; i < k; i++) buf[i] = d.readLong(); done += k;
                Arrays.sort(buf, 0, k); Path r = Files.createTempFile(dir, "run", ".bin");
                try (DataOutputStream o = out(r)) { for (int i = 0; i < k; i++) o.writeLong(buf[i]); }
                runs.add(r);
            }
        }
        return runs;
    }
    static Path merge(List<Path> group, Path dir) throws IOException {          // k-way merge with a heap of {value, run}
        Path dst = Files.createTempFile(dir, "merged", ".bin"); int k = group.size(); DataInputStream[] ins = new DataInputStream[k];
        long[] head = new long[k]; long[] left = new long[k];
        PriorityQueue<Integer> h = new PriorityQueue<>((a, b) -> Long.compare(head[a], head[b]));
        try (DataOutputStream o = out(dst)) {
            for (int i = 0; i < k; i++) { ins[i] = in(group.get(i), BUF / 4); left[i] = Files.size(group.get(i)) / 8; if (left[i] > 0) { head[i] = ins[i].readLong(); left[i]--; h.add(i); } }
            while (!h.isEmpty()) { int i = h.poll(); o.writeLong(head[i]); if (left[i] > 0) { head[i] = ins[i].readLong(); left[i]--; h.add(i); } }
        } finally { for (DataInputStream d : ins) if (d != null) d.close(); }
        for (Path p : group) Files.delete(p);
        return dst;
    }
    static Path external(Path src, Path dir, int fanIn, int[] passes) throws IOException {
        List<Path> runs = makeRuns(src, dir); passes[0] = 0;
        while (runs.size() > 1) { List<Path> next = new ArrayList<>(); for (int i = 0; i < runs.size(); i += fanIn) next.add(merge(runs.subList(i, Math.min(runs.size(), i + fanIn)), dir)); runs = next; passes[0]++; }
        return runs.get(0);
    }
    public static void main(String[] a) throws Exception {
        Path dir = Files.createTempDirectory("extsort");
        try {
            Path src = dir.resolve("input.bin"); Random r = new Random(6464); long sum = 0;
            try (DataOutputStream o = out(src)) { for (int i = 0; i < N; i++) { long v = r.nextLong(); sum += v; o.writeLong(v); } }
            System.out.printf("-- sorting %,d random longs (%,d MB); the external sort may hold %,d at a time (%,d MB), so it makes %d runs --%n", N, N * 8L / 1_000_000, MEM, MEM * 8L / 1_000_000, (N + MEM - 1) / MEM);
            for (int round = 1; round <= 2; round++) {                          // round 1 warms up the JIT and the page cache; round 2 is printed
                long t0 = System.nanoTime(); long[] all = new long[N];
                try (DataInputStream d = in(src, BUF)) { for (int i = 0; i < N; i++) all[i] = d.readLong(); }
                Arrays.sort(all); Path mem = dir.resolve("mem.bin"); try (DataOutputStream o = out(mem)) { for (long v : all) o.writeLong(v); }
                long tm = System.nanoTime() - t0; long[] cm = check(mem, N); Files.delete(mem); all = null;
                StringBuilder sb = new StringBuilder(String.format("in memory (32 MB array):        %,6.0f ms, sorted %s%n", tm / 1e6, cm[0] == 1 && cm[1] == sum ? "and complete" : "WRONG"));
                for (int f : new int[]{16, 4, 2}) {
                    int[] passes = new int[1]; long t1 = System.nanoTime(); Path res = external(src, dir, f, passes); long te = System.nanoTime() - t1;
                    long[] ce = check(res, N); Files.delete(res);
                    sb.append(String.format("external, fan-in %2d (%d pass%s): %,6.0f ms, sorted %s%n", f, passes[0], passes[0] == 1 ? "  " : "es", te / 1e6, ce[0] == 1 && ce[1] == sum ? "and complete" : "WRONG"));
                }
                for (int b : new int[]{0, 8192, 1 << 16}) {
                    long t2 = System.nanoTime(); long s2 = 0; try (DataInputStream d = in(src, b)) { for (int i = 0; i < 1_000_000; i++) s2 += d.readLong(); }
                    sb.append(String.format("reading 1,000,000 longs %-17s %,6.0f ms (checksum %d)%n", b == 0 ? "unbuffered:" : "with a " + (b >> 10) + " KB buffer:", (System.nanoTime() - t2) / 1e6, s2 & 0xff));
                }
                if (round == 2) System.out.print(sb);
            }
        } finally { try (var s = Files.list(dir)) { for (Path p : s.toList()) Files.deleteIfExists(p); } Files.deleteIfExists(dir); }
    }
}
```

Real output (JDK 21):

```text
-- sorting 4,000,000 random longs (32 MB); the external sort may hold 250,000 at a time (2 MB), so it makes 16 runs --
in memory (32 MB array):           561 ms, sorted and complete
external, fan-in 16 (1 pass  ):    890 ms, sorted and complete
external, fan-in  4 (2 passes):  1,214 ms, sorted and complete
external, fan-in  2 (4 passes):  1,560 ms, sorted and complete
reading 1,000,000 longs unbuffered:          357 ms (checksum 243)
reading 1,000,000 longs with a 8 KB buffer:     23 ms (checksum 243)
reading 1,000,000 longs with a 64 KB buffer:     31 ms (checksum 243)
```

What 7 runs showed:
- **In memory:** 537–589 ms. When the data fits (with room for the sort), this is the answer; the external sort is for when it doesn't.
- **External, 1 pass:** 802–896 ms; **2 passes:** 1,050–1,214 ms; **4 passes:** 1,433–1,560 ms. Each pass rewrites all 32 MB; in the 6 runs before the build, each extra pass added 173 to 286 ms (computed per run), all from the page cache. On a cold disk each pass would cost the time to read and write the whole file at the disk's speed, which is why fan-in matters more there.
- **Buffering:** an unbuffered `DataInputStream` took 295–380 ms for 1,000,000 longs, one system call each; an 8 KB `BufferedInputStream` took 21–30 ms. A 64 KB buffer took 30–42 ms, slower than 8 KB in 7 of 7 runs. I don't know why; my guess is that an 8 KB buffer stays in the CPU's fastest cache and a 64 KB one doesn't, but I didn't measure that.
- **The merge's input buffers** were 16 KB each (a quarter of the output's 64 KB), so a fan-in of 16 used about 256 KB of buffers: fan-in is limited by buffer memory, not by the heap of k entries.

## 5. Patterns in production practice
> **In one line:** sort-merge, partition-then-process, and bounded heaps, with the edge cases that break them.
>
> **Picture:** the librarian's standard methods.

- **External sort in a service:** sort chunks with `Arrays.sort` or `List.sort`, write them with `DataOutputStream` over a `BufferedOutputStream` (or a `FileChannel` with a large `ByteBuffer`), and merge with a `PriorityQueue` of run heads. Delete runs as soon as they are merged; put them on local disk, not on a network file system.
- **Sort-based GROUP BY or dedup:** after sorting, equal keys are adjacent, so one streaming pass groups or removes duplicates with O(1) memory. This is what databases do when a hash aggregate would not fit, as I know it (PostgreSQL's `work_mem` decides between hash and sort, and spills either to temporary files).
- **Hash-partition then process:** write P partition files in one pass, then process each in memory. If one partition is still too big because it has too many *keys*, partition it again with a different hash; if it is too big because one key has too many *rows*, handle that key specially: aggregate it on the fly, or, in a join, split the hot key's rows across workers and copy the other side's matching rows to each (Spark calls this salting, as I know it).
- **Top-K by frequency over huge data:** hash-partition by key so each key's counts are in one partition, count each partition in a `HashMap`, keep a bounded heap of the K best across partitions. If an approximate answer will do, a Count-Min Sketch with a heap needs far less memory (Day 49).
- **Unix:** `sort -S 1G -T /fast/disk --parallel=8 big.txt` is an external merge sort with a memory budget and a temp directory, as I know it; often the fastest tool for a one-off job.

## 6. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the librarian's drawers.

- `PriorityQueue` with a `Comparator` (lambda): a binary heap; `add` and `poll` are O(log n), `peek` O(1). Used for run heads, replacement selection and top-K.
- `Arrays.sort(long[])` (dual-pivot quicksort for primitives), `Arrays.sort(a, from, to)`, `Arrays.binarySearch` (the Zipf sampler's cumulative table).
- `DataOutputStream.writeLong` and `DataInputStream.readLong`: 8 bytes, big-endian; `BufferedInputStream` and `BufferedOutputStream` with a size: fewer system calls.
- `Files.newInputStream`, `Files.newOutputStream`, `Files.createTempDirectory`, `Files.createTempFile`, `Files.size`, `Files.list`, `Files.delete` and `deleteIfExists`: temp files, cleaned up in `finally`.
- `HashSet`, `ArrayList`, `List.subList`: keys per partition; groups of runs per merge.
- `Math.pow`, `Math.log`, `Math.floorMod`, `Long.compare`; `Random(seed)` with `nextInt`, `nextLong`, `nextDouble`; `System.nanoTime`.

## 7. Common mistakes
> **In one line:** the bugs and slow paths of big-data code in a JVM.
>
> **Picture:** the librarian's incident book.

- Reading a big file into a `List<String>` "because it's only a few GB" and hitting GC or `OutOfMemoryError`.
- Merging two runs at a time (fan-in 2): 7 passes for 100 runs instead of 1.
- Scanning every run's head instead of using a heap once there are more than a handful of runs.
- Unbuffered streams (`DataInputStream` straight on a `FileInputStream`): over ten times slower here.
- Hash partitioning and assuming partitions are equal: skew by rows, not just by keys.
- Sorting everything to take the top 100 (O(N log N) and N memory) instead of a heap of 100.
- Forgetting to delete temporary runs, or writing them to a small `/tmp` that fills up.
- Comparing records by a key that isn't total (NaN, nulls, locale-dependent string comparison), so the merge's output isn't sorted.

## 8. Every-corner checklist
> **In one line:** questions to answer before running the job.
>
> **Picture:** the inspector's list for the library.

- [ ] How big is the input, and how much memory may the job use (heap and buffers)?
- [ ] How many runs, what fan-in, how many passes?
- [ ] Where do temporary files go, how much space do they need (about the input's size per pass level), and who deletes them?
- [ ] Are reads and writes buffered, sequential, and large enough?
- [ ] For GROUP BY: how many distinct keys per partition? For a join: how many rows per key?
- [ ] What happens to a key too hot for any partition?
- [ ] Is the comparator total and consistent with equals?
- [ ] Can the job resume after a crash (keep finished runs, or redo cheaply)?

## 9. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the librarian explaining the method.

1. **Sort 100 GB with 1 GB of RAM?** About 100 runs of 1 GB (or about 50 with replacement selection), then one 100-way merge with 1 MB+ buffers per run; two reads and two writes of the data.
2. **How many passes?** ⌈log_F(runs)⌉ merge passes plus run generation; maximise F with memory / buffer size.
3. **Why a heap in the merge?** About 2·log₂ k comparisons a record against k − 1 (17.22 against 510.74 for 512 runs here).
4. **Top 100 of a billion values?** A min-heap of 100; each value costs one comparison, and about K·ln(N/K) replacements.
5. **GROUP BY runs out of memory?** Hash-partition to disk so each partition's distinct keys fit, or sort and group in one pass.
6. **A join runs out of memory on one partition?** A hot key: split its rows across workers and replicate the other side's rows for that key, or broadcast the small side.
7. **Why is reading slow?** No buffer: one system call per small read; wrap the stream in a `BufferedInputStream` or read big blocks.
8. **Replacement selection, why?** Runs about twice the memory on random input, and one run on sorted input, so fewer runs and maybe one pass fewer.

## 10. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the library desk.

- **A nightly export job started failing with `OutOfMemoryError` as the customer base grew.** It loads everything to sort; switch to chunked runs and a k-way merge, or have the database sort with a cursor and stream.
- **Deduplicating 3 billion event ids.** Hash-partition by id into P files sized for memory, deduplicate each with a `HashSet` (or sort and drop adjacent duplicates).
- **The merge step of an external sort takes hours on a network drive.** Many small random reads across hundreds of runs; put runs on local disk, use bigger buffers, fewer and larger runs.
- **One Spark task of a join runs for an hour while the others take a minute.** A hot key; salt it, or broadcast the smaller side.
- **"Top 10 customers by revenue" over a 2 TB table on a laptop.** Partition by customer, sum per partition, keep a heap of 10; or push it down to the database.

## 11. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on out-of-core processing; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-64-practice-problems.md](day-64-practice-problems.md).

- Runs of memory size (twice with replacement selection), then a k-way merge with a heap.
- Passes = ⌈log_F(runs)⌉; maximise fan-in; every pass rewrites everything.
- Partition by hash so each partition fits; skew in rows needs special handling.
- Top-K with a min-heap of K.
- Buffer every stream; read and write sequentially.
- Delete temporary files; check sortedness and a checksum.
