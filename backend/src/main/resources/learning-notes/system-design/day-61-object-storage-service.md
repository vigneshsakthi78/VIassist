# System Design Day 61: An Object Storage Service Like S3 (buckets and keys over a metadata service and a data service; 100 PB with 3 copies needs 18,750 disks and with Reed–Solomon RS(10,4) 8,750, but rebuilding one disk reads 160 TB instead of 16; a Markov model of disk failures, checked against simulation within 0.84 standard errors, giving 9.4 nines for 3 copies and 13.3 for RS(10,4) with 24-hour repair, while a burst killing 5% of disks at once loses more data with RS(6,3) than with 3 copies; placement across racks and zones, where RS(10,4) over 3 zones can't survive losing one; keys that grow with time sending 100% of writes to one metadata shard; and a real Reed–Solomon code in Java, timed)

**Goal:**
- Design a service that stores immutable blobs (photos, videos, backups, logs, data-lake files) by bucket and key, from bytes to terabytes, for years, at a fraction of the cost of block storage, without losing them.
- Know the choices that matter: **separating metadata from data**, **replication against erasure coding** (overhead, repair traffic, small objects), **durability math** and what it leaves out, **failure domains** (disk, rack, zone), **placement**, **metadata sharding** and hot key ranges, **multipart upload**, **consistency** of PUT, GET and LIST, and **garbage collection** of deleted data.
- Ready for: "Design S3", "Replication or erasure coding?", "How do you get 11 nines?", "What happens when a whole zone goes down?", "Why is LIST slow?", "Our uploads all hit one partition. Why?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Sizes, rates and failure rates in the estimates are assumptions. What I say about real systems (Amazon S3, Azure Storage, Ceph, Facebook's f4, Backblaze) is as I know it from their public documentation and papers; none of them was used today.
- `StoreEstimates`, `Durability` and `Placement` print the same output every run: the same md5 on 6 runs (`02f17080`, `dacc1aa9` and `43b889a0`), and the pasted output is a 7th. `Durability` part B and `Placement` are seeded simulations, not real hardware.
- `ErasureBench` is a real Reed–Solomon code over GF(2⁸). It checks itself on every pattern of lost chunks it should survive (it throws otherwise), then times encoding and rebuilding; its ranges come from 7 runs (6 before the build plus the one pasted).
- It builds on [Day 15](day-15-file-storage.md) (a file-sync product on top of a blob store), [Day 24](day-24-distributed-key-value-store.md) (partitioning and replication of a key-value store) and [Day 33](day-33-content-delivery-network.md) (caching objects at the edge).
- **Things I changed after a run:**
  - My first metadata-sharding run reset its count of the busiest shard after every late split, so the line for time-ordered keys reported "the last 4,999 PUTs". Each shard now has a stable id, and the busiest shard's share is averaged over windows of 1,000 PUTs. That still averaged in the first windows, when one to three shards existed, so the hashed layouts showed 17–19%; the share now covers only the last 50,000 PUTs (5.2% and 7.7%).
  - My first `ErasureBench` called the one-parity scheme "XOR". With my Cauchy matrix its coefficients aren't all 1, so it is a Reed–Solomon code with one parity chunk, RS(10,1); the label now says so (the cost is the same table lookup per byte).
  - The burst table first printed stripe counts rounded to whole numbers, so 0.4 lost stripes showed as 0; it now prints one decimal.
- **What the runs showed:**
  - **Erasure coding halves the disks:** for 100 PB, 3 copies need 300 PB raw on 18,750 disks; RS(10,4) needs 140 PB on 8,750, 10,000 fewer (53%). Rebuilding one failed disk reads 16 TB with copies and 160 TB with RS(10,4), about 0.9 GB/s of steady repair traffic across the cluster.
  - **Small objects break erasure coding:** a 4 KB object coded alone takes 57,344 bytes with RS(10,4) (14 times its size), against 12,288 with 3 copies; packed into 256 MB extents, it costs 1.4 times.
  - **Durability is a race between failure and repair:** with 2% of disks failing a year and 24-hour repair, a stripe's chance of loss in a year is 3.7 × 10⁻¹⁰ with 3 copies (9.4 nines) and 4.5 × 10⁻¹⁴ with RS(10,4) (13.3 nines); repairing in 6 hours instead adds 1.2 to 2.7 nines. The model agreed with a simulation within 0.84 standard errors.
  - **Correlated failures are the real risk:** if 5% of disks die at once, 3 copies lose 1.25 × 10⁻⁴ of stripes, RS(10,4) 4.3 × 10⁻⁴ and RS(6,3) 6.4 × 10⁻⁴; surviving more lost chunks doesn't help when a stripe also has more chunks that can be lost.
  - **Placement decides what a zone outage costs:** with chunks on any disks, losing one of 3 zones made 3.68% of 3-copy stripes and 52.50% of RS(10,4) stripes unreadable; spreading chunks evenly made 3 copies and RS(6,3) survive (0.00%), while RS(10,4) can't: 14 chunks over 3 zones put 5 in some zone, and 66.67% of stripes went dark.
  - **Time-ordered keys make one hot shard:** with range-partitioned metadata, every PUT of a time-ordered key went to the newest shard (100%), however often shards split; hashing spread them (5.2% for the busiest of 32), at the price of a one-minute LIST reading all 32 shards.
  - **Coding is cheap next to disks:** one thread encoded RS(10,4) at 588–697 MB/s and RS(6,3) at 659–830 MB/s, and rebuilt 4 lost chunks out of 30 MB in 44.0–50.0 ms.

---

## 1. The problem
> **In one line:** keep trillions of immutable blobs, from bytes to terabytes, readable by key for years, on hardware that fails every day.
>
> **Picture:** a warehouse of numbered boxes, with a catalogue at the front and staff who rebuild any box that gets crushed.

Clients PUT a blob under a bucket and key, GET it back, LIST keys by prefix and DELETE them. Objects are immutable: changing one means writing a new version. Users expect that what they stored is never lost, that a read right after a write sees it, and that storage costs cents per gigabyte per month. The hardware underneath loses a disk somewhere every day, a server every week, and sometimes a rack or a whole data centre.

## 2. Key definitions
> **In one line:** the words of object storage.
>
> **Picture:** the warehouse's glossary.

- **Bucket, key, object:** a bucket is a named namespace with its own settings; a key is any string inside it (the `/` is just a character, not a folder); an object is the bytes plus metadata (size, content type, checksum, version).
- **Metadata service:** maps `(bucket, key, version)` to where the bytes are. **Data service:** stores the bytes on disks, in chunks.
- **Replication (N copies):** the same chunk on N disks; survives N − 1 losses at N times the space.
- **Erasure coding, RS(k, m):** cut data into k chunks and compute m parity chunks, so that **any** k of the k + m rebuild the data. Survives m losses at (k + m) / k times the space. Rebuilding one chunk reads k chunks.
- **Stripe:** one set of k + m chunks coded together. **Extent:** a large append-only container (hundreds of MB) that holds many objects and is coded as one.
- **Durability:** the probability that data survives a year, often written as nines (11 nines = 99.999999999%). **Availability:** the probability that a request succeeds now.
- **MTTDL:** mean time to data loss. **AFR:** annual failure rate of a disk.
- **Failure domain:** things that fail together: a disk, a server, a rack (power, switch), a zone (a data centre or a group of them).

## 3. Step 1: requirements
> **In one line:** PUT, GET, LIST and DELETE on buckets and keys, durable far beyond the hardware, cheap per byte.
>
> **Picture:** the warehouse's contract.

**Functional:**
- Create buckets; PUT, GET (also byte ranges), HEAD, DELETE and LIST objects by prefix, page by page.
- Large uploads in parts (multipart upload), resumable.
- Versioning, lifecycle rules (expire or move to a colder class), access control per bucket and object.

**Non-functional:**
- Durability of at least 11 nines a year for each object; availability of 99.9–99.99% for reads.
- Strong read-after-write: a GET or LIST right after a successful PUT sees it.
- Scale: hundreds of PB, hundreds of billions of objects, hundreds of thousands of requests a second.
- Throughput for big objects (GB/s per client with parallel parts); tens of ms to the first byte for small ones.
- Cost: storage overhead well under 3 times; repair must not swamp the network.

## 4. Step 2: estimates
> **In one line:** the bytes decide the disks, the object count decides the metadata, and the code decides both overhead and repair traffic.
>
> **Picture:** the warehouse's budget sheet.

```java
public class StoreEstimates {
    public static void main(String[] args) {
        double PB = 1e15, TB = 1e12, MB = 1e6;
        double logical = 100 * PB, objects = 200e9, put = 50_000, get = 150_000, peak = 3;
        double disk = 20 * TB, fill = 0.80, perServer = 24, afr = 0.02;
        System.out.println("-- assumptions: 100 PB stored, 200 billion objects, 50,000 PUT/s and 150,000 GET/s on average (peak x3), 20 TB disks filled to 80%, 24 disks a server, 2% of disks fail a year --");
        System.out.printf("average object: %,.0f KB%n", logical / objects / 1e3);
        System.out.printf("ingest: %,.0f GB/s logical on average, %,.0f GB/s at peak; reads %,.0f GB/s on average%n", put * logical / objects / 1e9, peak * put * logical / objects / 1e9, get * logical / objects / 1e9);
        String[] name = {"3 copies", "RS(6,3)", "RS(10,4)"}; int[] k = {1, 6, 10}, m = {2, 3, 4};
        System.out.println("scheme   | overhead |  raw PB |  disks | servers | disk failures/day | read to rebuild one disk | lost chunks tolerated");
        for (int s = 0; s < 3; s++) {
            double over = (double) (k[s] + m[s]) / k[s], raw = logical * over, disks = Math.ceil(raw / (disk * fill));
            double fails = disks * afr / 365, rebuild = disk * fill * k[s];
            System.out.printf("%-8s | %8.2f | %7.0f | %,6.0f | %,7.0f | %17.1f | %,13.0f TB          | %d%n", name[s], over, raw / PB, disks, Math.ceil(disks / perServer), fails, rebuild / TB, m[s]);
        }
        double d3 = Math.ceil(logical * 3 / (disk * fill)), d14 = Math.ceil(logical * 1.4 / (disk * fill));
        System.out.printf("RS(10,4) instead of 3 copies saves %,.0f disks (%.0f%%)%n", d3 - d14, 100 * (d3 - d14) / d3);
        double fails14 = d14 * afr / 365;
        System.out.printf("repair reads for RS(10,4): %.1f failures/day x %,.0f TB = %,.0f TB/day = %.1f GB/s across the cluster%n", fails14, disk * fill * 10 / TB, fails14 * disk * fill * 10 / TB, fails14 * disk * fill * 10 / 86400 / 1e9);
        double metaBytes = 400, meta = objects * metaBytes;
        System.out.printf("metadata: %,.0f billion objects x %,.0f bytes = %,.0f TB, %,.0f TB with 3 replicas; %,.0f shards of 1 TB before replication%n", objects / 1e9, metaBytes, meta / TB, 3 * meta / TB, Math.ceil(meta / TB));
        System.out.printf("metadata requests: %,.0f/s on average, %,.0f/s at peak (every PUT and GET touches it)%n", put + get, peak * (put + get));
        System.out.println("-- a 4 KB object, stored alone, with chunks rounded up to 4 KB disk blocks --");
        for (int s = 0; s < 3; s++) {
            double obj = 4096, chunk = Math.ceil(obj / k[s]), blocks = Math.ceil(chunk / 4096) * 4096 * (k[s] + m[s]);
            System.out.printf("%-8s: chunks of %,.0f bytes, %,.0f bytes on disk = %.1f x the object%n", name[s], chunk, blocks, blocks / obj);
        }
        System.out.printf("packed into 256 MB extents and coded as one: RS(10,4) stays at 1.4 x; %,.0f objects of 4 KB per extent%n", 256 * MB / 4096);
    }
}
```

Real output (JDK 21):

```text
-- assumptions: 100 PB stored, 200 billion objects, 50,000 PUT/s and 150,000 GET/s on average (peak x3), 20 TB disks filled to 80%, 24 disks a server, 2% of disks fail a year --
average object: 500 KB
ingest: 25 GB/s logical on average, 75 GB/s at peak; reads 75 GB/s on average
scheme   | overhead |  raw PB |  disks | servers | disk failures/day | read to rebuild one disk | lost chunks tolerated
3 copies |     3.00 |     300 | 18,750 |     782 |               1.0 |            16 TB          | 2
RS(6,3)  |     1.50 |     150 |  9,375 |     391 |               0.5 |            96 TB          | 3
RS(10,4) |     1.40 |     140 |  8,750 |     365 |               0.5 |           160 TB          | 4
RS(10,4) instead of 3 copies saves 10,000 disks (53%)
repair reads for RS(10,4): 0.5 failures/day x 160 TB = 77 TB/day = 0.9 GB/s across the cluster
metadata: 200 billion objects x 400 bytes = 80 TB, 240 TB with 3 replicas; 80 shards of 1 TB before replication
metadata requests: 200,000/s on average, 600,000/s at peak (every PUT and GET touches it)
-- a 4 KB object, stored alone, with chunks rounded up to 4 KB disk blocks --
3 copies: chunks of 4,096 bytes, 12,288 bytes on disk = 3.0 x the object
RS(6,3) : chunks of 683 bytes, 36,864 bytes on disk = 9.0 x the object
RS(10,4): chunks of 410 bytes, 57,344 bytes on disk = 14.0 x the object
packed into 256 MB extents and coded as one: RS(10,4) stays at 1.4 x; 62,500 objects of 4 KB per extent
```

What the numbers say:
- **Erasure coding is the big saving:** 3 copies of 100 PB need 300 PB raw (18,750 disks of 20 TB at 80% full, 782 servers); RS(6,3) halves it (150 PB, 9,375 disks); RS(10,4) needs 140 PB, 8,750 disks, 10,000 fewer than copies (53%), and survives 4 lost chunks instead of 2.
- **The price is repair traffic:** about one disk fails a day with copies and 0.5 with RS(10,4), but rebuilding one RS(10,4) disk reads ten chunks for every chunk rebuilt: 160 TB, against 16 TB for copies. That is 77 TB a day, 0.9 GB/s of background reads spread over the cluster, which the network must carry next to the users' 25 GB/s of writes and 75 GB/s of reads.
- **Metadata is small in bytes but large in requests:** 200 billion objects at 400 bytes is 80 TB (240 TB with 3 replicas), but every PUT and GET touches it: 200,000 requests a second on average, 600,000 at peak. It must be sharded (80 shards of 1 TB here) and its hot ranges must split.
- **Small objects ruin erasure coding:** a 4 KB object cut into 10 chunks of 410 bytes still takes a 4 KB block per chunk: 57,344 bytes, 14 times its size; RS(6,3) is 9 times; 3 copies 3 times. So small objects are appended into large extents (62,500 objects of 4 KB per 256 MB extent), and the extent is coded as a whole.

## 5. Step 3: the API
> **In one line:** a REST API on buckets and keys, plus a three-step upload for large objects.
>
> **Picture:** the warehouse's counter.

- `PUT /{bucket}/{key}` with the bytes and a `Content-MD5` (or other checksum) header → `200 {ETag, versionId}`. The PUT returns only after the data is durable and the metadata committed.
- `GET /{bucket}/{key}` (optional `Range: bytes=a-b`, `versionId`) → the bytes; `HEAD` → the metadata.
- `DELETE /{bucket}/{key}` → with versioning, writes a delete marker; without it, removes the key (the bytes are freed later).
- `GET /{bucket}?list-type=2&prefix=logs/2026-12-06/&delimiter=/&max-keys=1000&continuation-token=...` → keys in lexicographic order, plus "common prefixes" when a delimiter is given (which is how folders are shown).
- **Multipart upload:** `POST /{bucket}/{key}?uploads` → `uploadId`; `PUT ...?partNumber=n&uploadId=...` for each part (in parallel, retried on their own) → an ETag per part; `POST ...?uploadId=...` with the list of parts completes it, atomically. As I know S3's limits: parts of 5 MB to 5 GB, up to 10,000 parts, objects up to 5 TB.
- Requests are signed (an HMAC of the request with the caller's secret key), and pre-signed URLs let a browser upload or download directly for a limited time.

## 6. Step 4: the data model
> **In one line:** metadata rows say where the bytes are; data nodes hold extents of chunks; nothing points the other way except for garbage collection.
>
> **Picture:** the catalogue cards and the boxes on the shelves.

- **Bucket table:** `bucket -> {owner, region, versioning, policies, lifecycle}` (small, cached everywhere).
- **Object table (sharded by bucket and key range):** `(bucket, key, version) -> {size, checksum, created, storageClass, placement: [(extentId, offset, length)], deleteMarker}`; the newest version is found by sorting versions in descending order.
- **Extent table (on the placement service):** `extentId -> {scheme RS(10,4), state open|sealed, chunks: [(node, disk)] × 14}`.
- **On the data nodes:** append-only extent files; each chunk has a checksum per block, checked on every read and by background scrubbing.
- **Multipart:** `uploadId -> {bucket, key, parts: [(n, extent range, ETag)]}`, removed when completed or aborted.

## 7. Step 5: the high-level design
> **In one line:** a stateless front end checks the request, the metadata service says where, the data service stores the chunks, and background workers repair, scrub and collect garbage.
>
> **Picture:** the counter staff, the catalogue, the shelves, and the night shift.

```text
 clients ──HTTPS──> load balancers ──> front-end (stateless: auth, signatures, quotas, routing)
                                          │                       │
                       metadata service <─┘                       └─> data service (storage nodes)
                (sharded, replicated, consensus)                       extents of chunks on disks,
                 (bucket, key, version) -> extents                      spread over racks and zones
                                          │                                   ▲
                                          └──── placement service ────────────┘
                                                (which disks for a new extent; disk health)
 background: repair (rebuild lost chunks)  ·  scrubbing (read and checksum everything)
             garbage collection (free deleted data, compact extents)  ·  lifecycle (expire, move to cold)
```

- **A PUT:** the front end authenticates, streams the bytes to an open extent's k + m nodes (coding as it goes, or replicating first and coding when the extent is sealed), waits until enough chunks are durable, then commits the metadata row. Only then does it return 200. A failed PUT leaves unreferenced bytes for garbage collection, never a metadata row pointing at missing data.
- **A GET:** look up the metadata, read the k data chunks directly (no decoding when they are all there); if one is slow or missing, read a parity chunk and decode (a **degraded read**). Popular objects are cached in the front end or a CDN.
- **Two write paths** (as I know it, common in real systems): small objects are written as 3 copies into an open extent; when the extent is full and sealed, a background job erasure-codes it and drops the copies. This keeps the write path short and still gets 1.4 times overhead at rest.
- **Separation:** metadata and data scale independently; the data nodes know nothing about keys.

## 8. Deep dive: how durable is it? (the Markov model and its blind spots)
> **In one line:** data is lost when more chunks of a stripe fail than it tolerates before repair finishes, so faster repair and more tolerance both add nines, and correlated failures take most of them away.
>
> **Picture:** a juggler (repair) catching balls (failed chunks) before too many hit the floor.

`Durability` part A models one stripe: each healthy chunk fails at a rate from the disk's AFR, one failed chunk at a time is rebuilt with a mean repair time, and the stripe is lost once more than m chunks are down. It solves the expected time to loss (MTTDL) exactly. Part B checks the solver against a simulation of 20,000 stripes at made-up high rates. Part C asks what fraction of stripes die if a fraction of all disks fails at once.

```java
import java.util.*;

public class Durability {
    // Expected hours until a stripe of n chunks loses more than m, starting with none failed.
    // Each healthy chunk fails at rate lam; one failed chunk at a time is rebuilt at rate mu.
    static double mttdl(int n, int m, double lam, double mu) {
        int S = m + 1; double[][] a = new double[S][S + 1];
        for (int i = 0; i < S; i++) {
            double up = (n - i) * lam, down = i > 0 ? mu : 0;
            a[i][i] = up + down; if (i + 1 < S) a[i][i + 1] = -up; if (i > 0) a[i][i - 1] = -down; a[i][S] = 1;
        }
        for (int c = 0; c < S; c++) {                       // Gaussian elimination (the matrix is diagonally dominant)
            for (int r = c + 1; r < S; r++) { double f = a[r][c] / a[c][c]; for (int j = c; j <= S; j++) a[r][j] -= f * a[c][j]; }
        }
        double[] t = new double[S];
        for (int r = S - 1; r >= 0; r--) { double v = a[r][S]; for (int j = r + 1; j < S; j++) v -= a[r][j] * t[j]; t[r] = v / a[r][r]; }
        return t[0];
    }
    static double simulate(int n, int m, double lam, double mu, Random rnd) {
        int failed = 0; double time = 0;
        while (failed <= m) {
            double up = (n - failed) * lam, down = failed > 0 ? mu : 0, total = up + down;
            time += -Math.log(1 - rnd.nextDouble()) / total;
            if (rnd.nextDouble() * total < up) failed++; else failed--;
        }
        return time;
    }
    static double binomTail(int n, int m, double p) {        // P(more than m of n fail)
        double s = 0;
        for (int j = m + 1; j <= n; j++) { double c = 1; for (int i = 0; i < j; i++) c = c * (n - i) / (i + 1); s += c * Math.pow(p, j) * Math.pow(1 - p, n - j); }
        return s;
    }
    public static void main(String[] args) {
        String[] name = {"3 copies", "RS(6,3)", "RS(10,4)"}; int[] n = {3, 9, 14}, m = {2, 3, 4};
        double extents = 100e15 / 256e6;
        System.out.println("-- A. independent disk failures: time to data loss for one stripe (Markov model), and what it means for 100 PB in stripes of 256 MB of data --");
        System.out.println("scheme   | AFR | repair | MTTDL (years)    | P(loss in a year) | nines | stripes lost a year");
        for (double afr : new double[]{0.02, 0.05})
            for (double rep : new double[]{24, 6})
                for (int s = 0; s < 3; s++) {
                    double lam = -Math.log(1 - afr) / 8760, years = mttdl(n[s], m[s], lam, 1 / rep) / 8760, p = 1 - Math.exp(-1 / years);
                    System.out.printf("%-8s | %2.0f%% | %4.0f h | %16.3e | %17.3e | %5.1f | %.2e%n", name[s], afr * 100, rep, years, p, -Math.log10(p), p * extents);
                }
        System.out.println("-- B. checking the model: simulated failures and repairs at made-up high rates (20,000 stripes each) --");
        Random rnd = new Random(61);
        double[][] rates = {{0.01, 0.1}, {0.02, 0.5}, {0.005, 0.2}};
        for (int s = 0; s < 3; s++) {
            double lam = rates[s][0], mu = rates[s][1], model = mttdl(n[s], m[s], lam, mu), sum = 0, sq = 0; int T = 20_000;
            for (int i = 0; i < T; i++) { double t = simulate(n[s], m[s], lam, mu, rnd); sum += t; sq += t * t; }
            double mean = sum / T, se = Math.sqrt((sq / T - mean * mean) / T);
            System.out.printf("%-8s lam %.3f/h mu %.1f/h: model %,.1f h, simulated %,.1f h +- %,.1f (difference %+.2f standard errors)%n", name[s], lam, mu, model, mean, se, (mean - model) / se);
        }
        System.out.println("-- C. a correlated burst: a fraction of all disks dies at once (a bad firmware batch, a power event), before any repair --");
        for (double p : new double[]{0.001, 0.01, 0.05}) {
            StringBuilder b = new StringBuilder(String.format("%4.1f%% of disks: ", p * 100));
            for (int s = 0; s < 3; s++) { double q = binomTail(n[s], m[s], p); b.append(String.format("%s %.2e (%,.1f stripes)%s", name[s], q, q * extents, s < 2 ? ", " : "")); }
            System.out.println(b);
        }
    }
}
```

Real output (JDK 21):

```text
-- A. independent disk failures: time to data loss for one stripe (Markov model), and what it means for 100 PB in stripes of 256 MB of data --
scheme   | AFR | repair | MTTDL (years)    | P(loss in a year) | nines | stripes lost a year
3 copies |  2% |   24 h |        2.693e+09 |         3.713e-10 |   9.4 | 1.45e-01
RS(6,3)  |  2% |   24 h |        9.661e+10 |         1.035e-11 |  11.0 | 4.04e-03
RS(10,4) |  2% |   24 h |        2.201e+13 |         4.541e-14 |  13.3 | 1.77e-05
3 copies |  2% |    6 h |        4.309e+10 |         2.321e-11 |  10.6 | 9.07e-03
RS(6,3)  |  2% |    6 h |        6.179e+12 |         1.619e-13 |  12.8 | 6.32e-05
RS(10,4) |  2% |    6 h |        7.277e+15 |         1.110e-16 |  16.0 | 4.34e-08
3 copies |  5% |   24 h |        1.646e+08 |         6.074e-09 |   8.2 | 2.37e+00
RS(6,3)  |  5% |   24 h |        2.328e+09 |         4.296e-10 |   9.4 | 1.68e-01
RS(10,4) |  5% |   24 h |        2.088e+11 |         4.790e-12 |  11.3 | 1.87e-03
3 copies |  5% |    6 h |        2.633e+09 |         3.798e-10 |   9.4 | 1.48e-01
RS(6,3)  |  5% |    6 h |        1.488e+11 |         6.723e-12 |  11.2 | 2.63e-03
RS(10,4) |  5% |    6 h |        5.343e+13 |         1.876e-14 |  13.7 | 7.33e-06
-- B. checking the model: simulated failures and repairs at made-up high rates (20,000 stripes each) --
3 copies lam 0.010/h mu 0.1/h: model 2,516.7 h, simulated 2,525.9 h +- 17.6 (difference +0.52 standard errors)
RS(6,3)  lam 0.020/h mu 0.5/h: model 510.1 h, simulated 507.1 h +- 3.5 (difference -0.84 standard errors)
RS(10,4) lam 0.005/h mu 0.2/h: model 4,298.4 h, simulated 4,310.0 h +- 30.7 (difference +0.38 standard errors)
-- C. a correlated burst: a fraction of all disks dies at once (a bad firmware batch, a power event), before any repair --
 0.1% of disks: 3 copies 1.00e-09 (0.4 stripes), RS(6,3) 1.25e-10 (0.0 stripes), RS(10,4) 1.99e-12 (0.0 stripes)
 1.0% of disks: 3 copies 1.00e-06 (390.6 stripes), RS(6,3) 1.21e-06 (472.8 stripes), RS(10,4) 1.86e-07 (72.5 stripes)
 5.0% of disks: 3 copies 1.25e-04 (48,828.1 stripes), RS(6,3) 6.43e-04 (251,005.7 stripes), RS(10,4) 4.27e-04 (166,949.4 stripes)
```

- **More tolerance, many more nines:** with 2% AFR and 24-hour repair, 3 copies give 9.4 nines per stripe-year, RS(6,3) 11.0, RS(10,4) 13.3. For 100 PB in 390 million stripes of 256 MB, that is 0.145 stripes lost a year with copies and 1.8 × 10⁻⁵ with RS(10,4).
- **Faster repair adds nines:** at 6 hours instead of 24, 3 copies reach 10.6, RS(10,4) 16.0. Each tolerated failure multiplies the gain, because the stripe must lose m + 1 chunks within overlapping repair windows. This is why repair is parallel: a failed disk's chunks are rebuilt by many nodes at once, not copied to one spare.
- **Worse disks cost nines:** at 5% AFR and 24 hours, copies drop to 8.2 and RS(10,4) to 11.3.
- **The model is right about itself:** at high rates, the simulated mean time to loss matched the solver within 0.84 standard errors for all three schemes.
- **But it assumes failures are independent,** and they aren't: disks from one batch fail together, a rack loses power, a bug corrupts many disks. In part C, if 5% of disks die at once, 3 copies lose 1.25 × 10⁻⁴ of stripes (48,828), RS(10,4) 4.27 × 10⁻⁴ (166,949) and RS(6,3) 6.43 × 10⁻⁴ (251,006). At 1%, RS(6,3) is still slightly worse than copies. Tolerating m losses out of n chunks helps less than it seems when n is large, because there are far more ways to lose m + 1 of 14 than 3 of 3.
- **What real systems add:** placement across failure domains (section 9), checksums on every read and background scrubbing (latent sector errors are found before a second failure needs that chunk), and protection against people and software: versioning, delete protection, and a copy in another region. As I know it, S3's "11 nines" is a design target for a single region's storage classes; the largest real-world losses I know of came from software and operator errors, not from independent disk failures.

## 9. Deep dive: placement and failure domains
> **In one line:** put each chunk of a stripe in a different rack, and spread them over zones so that a zone outage never takes more than m.
>
> **Picture:** never keep all the spare keys in the same drawer, or the same house.

`Placement` part A places 100,000 stripes on 3 zones × 10 racks × 20 disks in three ways: any distinct disks; distinct racks; distinct racks spread evenly across zones (chunk i goes to zone (i + stripe) mod 3). It then counts stripes that can't be read while one rack, or one zone, is down.

```java
import java.util.*;

public class Placement {
    static final int AZ = 3, RACKS = 10, DISKS = 20, ALL = AZ * RACKS * DISKS;   // disk d: AZ d / 200, rack d / 20
    // Choose n distinct disks for one stripe under a policy: 0 any disks, 1 distinct racks, 2 distinct racks spread evenly over AZs.
    static int[] place(int n, int policy, int stripe, Random r) {
        int[] d = new int[n]; Set<Integer> used = new HashSet<>();
        for (int i = 0; i < n; i++) {
            int x;
            do {
                if (policy == 0) x = r.nextInt(ALL);
                else if (policy == 1) x = r.nextInt(AZ * RACKS) * DISKS + r.nextInt(DISKS);
                else { int az = (i + stripe) % AZ; x = (az * RACKS + r.nextInt(RACKS)) * DISKS + r.nextInt(DISKS); }
            } while (policy == 0 ? used.contains(x) : used.contains(x / DISKS));
            used.add(policy == 0 ? x : x / DISKS); d[i] = x;
        }
        return d;
    }
    static long hash(long x) { x *= 0x9E3779B97F4A7C15L; x ^= x >>> 31; x *= 0xBF58476D1CE4E5B9L; return x ^ (x >>> 29); }
    // Range partitions: boundaries sorted; key k goes to the first partition whose upper bound is > k.
    static int shardOf(List<Long> bounds, long k) { int i = Collections.binarySearch(bounds, k + 1); return i >= 0 ? i : -i - 1; }

    static long key(int h, long t) {                      // t = the key's position in time order
        if (h == 0) return t;
        if (h == 1) return hash(t) & (Long.MAX_VALUE - 1);
        return (Math.floorMod(hash(t), 16L) << 40) | t;
    }

    public static void main(String[] args) {
        String[] name = {"3 copies", "RS(6,3)", "RS(10,4)"}; int[] n = {3, 9, 14}, m = {2, 3, 4};
        String[] pol = {"any disks", "distinct racks", "racks, even over AZs"};
        System.out.println("-- A. 3 AZs x 10 racks x 20 disks; 100,000 stripes per row; % of stripes that can't be read while one rack (or one AZ) is down --");
        System.out.println("scheme   | placement            | one rack down | one AZ down | most chunks in one AZ");
        for (int s = 0; s < 3; s++)
            for (int p = 0; p < 3; p++) {
                Random r = new Random(6100 + 10 * s + p); int S = 100_000; long rackLost = 0, azLost = 0; int maxAz = 0;
                for (int st = 0; st < S; st++) {
                    int[] d = place(n[s], p, st, r); int[] perRack = new int[AZ * RACKS], perAz = new int[AZ];
                    for (int x : d) { perRack[x / DISKS]++; perAz[x / (RACKS * DISKS)]++; }
                    for (int c : perRack) if (c > m[s]) rackLost++;
                    for (int c : perAz) { if (c > m[s]) azLost++; maxAz = Math.max(maxAz, c); }
                }
                System.out.printf("%-8s | %-20s | %12.4f%% | %10.2f%% | %d%n", name[s], pol[p], 100.0 * rackLost / S / (AZ * RACKS), 100.0 * azLost / S / AZ, maxAz);
            }
        System.out.println("-- B. object keys that grow with time (logs/2026-12-06T10:15:02-000123): 200,000 PUTs into metadata shards that split at 10,000 keys --");
        int W = 200_000, SPLIT = 10_000;
        String[] how = {"range on the key", "range on hash(key)", "range on (hash(key) % 16, key)"};
        for (int h = 0; h < 3; h++) {
            List<Long> bounds = new ArrayList<>(List.of(Long.MAX_VALUE)); List<List<Long>> shards = new ArrayList<>(); shards.add(new ArrayList<>());
            List<Integer> ids = new ArrayList<>(List.of(0)); int nextId = 1; Map<Integer, Integer> window = new HashMap<>(); double shareSum = 0; int windows = 0;
            for (long t = 0; t < W; t++) {
                int i = shardOf(bounds, key(h, t)); List<Long> sh = shards.get(i); sh.add(key(h, t));
                window.merge(ids.get(i), 1, Integer::sum);
                if (sh.size() > SPLIT) {                       // split at the median key; the right half gets a new shard id
                    Collections.sort(sh); long mid = sh.get(sh.size() / 2);
                    shards.set(i, new ArrayList<>(sh.subList(0, sh.size() / 2))); shards.add(i + 1, new ArrayList<>(sh.subList(sh.size() / 2, sh.size())));
                    bounds.add(i, mid - 1); ids.add(i + 1, nextId++);
                }
                if ((t + 1) % 1_000 == 0) { if (t >= W - 50_000) { shareSum += Collections.max(window.values()) / 1_000.0; windows++; } window.clear(); }
            }
            Set<Integer> touched = new TreeSet<>();                 // LIST of one minute: the keys written at t = 60,000 .. 60,999
            for (long t = 60_000; t < 61_000; t++) touched.add(shardOf(bounds, key(h, t)));
            System.out.printf("%-31s: %2d shards; over the last 50,000 PUTs, in each 1,000 the busiest shard took %5.1f%% on average; listing one minute of keys reads %2d shard(s)%n", how[h], shards.size(), 100 * shareSum / windows, touched.size());
        }
    }
}
```

Real output (JDK 21):

```text
-- A. 3 AZs x 10 racks x 20 disks; 100,000 stripes per row; % of stripes that can't be read while one rack (or one AZ) is down --
scheme   | placement            | one rack down | one AZ down | most chunks in one AZ
3 copies | any disks            |       0.0036% |       3.68% | 3
3 copies | distinct racks       |       0.0000% |       2.94% | 3
3 copies | racks, even over AZs |       0.0000% |       0.00% | 1
RS(6,3)  | any disks            |       0.0104% |      35.03% | 9
RS(6,3)  | distinct racks       |       0.0000% |      33.05% | 8
RS(6,3)  | racks, even over AZs |       0.0000% |       0.00% | 3
RS(10,4) | any disks            |       0.0036% |      52.50% | 13
RS(10,4) | distinct racks       |       0.0000% |      55.05% | 10
RS(10,4) | racks, even over AZs |       0.0000% |      66.67% | 5
-- B. object keys that grow with time (logs/2026-12-06T10:15:02-000123): 200,000 PUTs into metadata shards that split at 10,000 keys --
range on the key               : 39 shards; over the last 50,000 PUTs, in each 1,000 the busiest shard took 100.0% on average; listing one minute of keys reads  1 shard(s)
range on hash(key)             : 32 shards; over the last 50,000 PUTs, in each 1,000 the busiest shard took   5.2% on average; listing one minute of keys reads 32 shard(s)
range on (hash(key) % 16, key) : 32 shards; over the last 50,000 PUTs, in each 1,000 the busiest shard took   7.7% on average; listing one minute of keys reads 16 shard(s)
```

- **Distinct racks make rack failures harmless:** with any disks, one rack down made 0.0036% to 0.0104% of stripes unreadable (some stripes had more than m chunks in one rack); with distinct racks, 0.0000% for every scheme.
- **Zones need explicit spreading:** with racks chosen at random, a zone outage still made 2.94% of 3-copy stripes, 33.05% of RS(6,3) and 55.05% of RS(10,4) unreadable. Spread evenly, 3 copies (one per zone) and RS(6,3) (3 per zone, exactly m) lost nothing.
- **A code must fit the zones:** RS(10,4) has 14 chunks; over 3 zones some zone holds 5 > 4, so it can never survive a zone outage, and evenly spread it was worse (66.67%) than random (52.50%), because every stripe then has two zones with 5 chunks. Rule: with z zones, need m ≥ ⌈(k + m) / z⌉. RS(6,3) meets it at 1.5 times overhead; 3 copies at 3 times. As I know it, real systems also use wider codes across more zones, or local reconstruction codes (Azure's LRC) so that most repairs read fewer chunks, and Facebook's f4 coded within a data centre and added an XOR copy across data centres.
- **Unavailable is not lost:** a zone that comes back brings its chunks back; but while it is down, reads of those stripes fail, and if it never returns (a fire), the data is gone. So zone spreading is about durability as well as availability.
- **Placement service:** picks disks for a new extent by these rules, avoids full or failing disks, and balances load (CRUSH in Ceph computes placement from a map, as I know it, instead of storing it).

## 10. Deep dive: metadata, LIST, and hot key ranges
> **In one line:** keep metadata range-partitioned so LIST is a scan, split hot ranges, and remember that keys growing with time all land on the last range.
>
> **Picture:** a catalogue sorted by name, where every new card starts with today's date and goes into the last drawer.

`Placement` part B (in the block above) writes 200,000 keys that grow with time (like `logs/2026-12-06T10:15:02-...`) into metadata shards that split at the median when they reach 10,000 keys, in three layouts.

- **Range partitioning on the key** keeps LIST cheap: one minute of keys was in 1 shard. But every new key is the largest so far, so 100.0% of PUTs went to the newest shard, however often it split; splitting just left 39 shards behind, half-full and never written again.
- **Hashing the key** spread writes (the busiest of 32 shards took 5.2% of each 1,000 PUTs, against 3.1% for a perfect spread), but a LIST of one minute had to read all 32 shards and merge them in order.
- **A small hash prefix (16 values) on a range layout** is the compromise: the busiest took 7.7% (the even share is 6.25%), and one minute's LIST reads 16 shards.
- **What S3 does, as I know it:** it partitions by key prefix and splits busy prefixes automatically, with a documented rate of at least 3,500 writes and 5,500 reads a second per prefix; customers who need more spread keys over several prefixes. Since December 2020, PUT, GET and LIST are strongly consistent.
- **Strong consistency** comes from the metadata service: each shard is a replicated log (Raft or Paxos, [LLD Day 61](../low-level-design/day-61-raft-log-replication.md)), and a PUT is visible once its metadata row commits. Data is written first, so a committed row never points at missing bytes.
- **LIST is a scan with a cursor:** the continuation token is the last key returned, so listing is stable even while keys are added. A delimiter turns `photos/2026/` and `photos/2025/` into "common prefixes" without listing every key below them.

## 11. Deep dive: erasure coding, for real (timed)
> **In one line:** Reed–Solomon is a matrix multiply over a 256-element field; one thread codes hundreds of MB a second, so disks and network, not CPU, set the cost.
>
> **Picture:** ten numbered cards plus four "checksum" cards, from which any ten rebuild all of them.

`ErasureBench` implements RS(k, m) over GF(2⁸): the k data chunks are stored as they are, and parity chunk i is Σ C[i][j] · data[j], byte by byte, where C is a Cauchy matrix (every square submatrix is invertible, so any k chunks determine the data). Multiplication uses a 64 KB table. To rebuild, it takes the rows of the k surviving chunks, inverts that k × k matrix and multiplies. It first checks every pattern of m lost chunks for three codes, then times encoding 30 MB and rebuilding the most chunks each code can lose.

```java
import java.util.*;

public class ErasureBench {
    static final byte[][] MUL = new byte[256][256]; static final int[] EXP = new int[512], LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) { EXP[i] = x; LOG[x] = i; x <<= 1; if (x >= 256) x ^= 0x11d; }  // GF(2^8), polynomial 0x11d
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
        for (int a = 1; a < 256; a++) for (int b = 1; b < 256; b++) MUL[a][b] = (byte) EXP[LOG[a] + LOG[b]];
    }
    static int mul(int a, int b) { return MUL[a][b] & 0xff; }
    static int inv(int a) { return EXP[255 - LOG[a]]; }
    // Row r of the (k+m) x k coding matrix: rows 0..k-1 are the identity (data stored as is), parity rows are a Cauchy matrix 1/(x_i + y_j).
    static int[] row(int k, int m, int r) {
        int[] v = new int[k];
        if (r < k) v[r] = 1; else for (int j = 0; j < k; j++) v[j] = inv((r - k) ^ (m + j));
        return v;
    }
    static void combine(int[] coef, byte[][] in, byte[] out) {          // out = sum of coef[j] * in[j], bytewise in GF(2^8)
        Arrays.fill(out, (byte) 0);
        for (int j = 0; j < coef.length; j++) { if (coef[j] == 0) continue; byte[] t = MUL[coef[j]], src = in[j]; for (int b = 0; b < out.length; b++) out[b] ^= t[src[b] & 0xff]; }
    }
    static byte[][] encode(int k, int m, byte[][] data) {
        byte[][] p = new byte[m][data[0].length];
        for (int i = 0; i < m; i++) combine(row(k, m, k + i), data, p[i]);
        return p;
    }
    static int[][] invert(int[][] a) {                                   // Gauss-Jordan over GF(2^8)
        int n = a.length; int[][] w = new int[n][2 * n];
        for (int i = 0; i < n; i++) { System.arraycopy(a[i], 0, w[i], 0, n); w[i][n + i] = 1; }
        for (int c = 0; c < n; c++) {
            int p = c; while (w[p][c] == 0) p++;
            int[] t = w[p]; w[p] = w[c]; w[c] = t;
            int f = inv(w[c][c]); for (int j = 0; j < 2 * n; j++) w[c][j] = mul(w[c][j], f);
            for (int r = 0; r < n; r++) if (r != c && w[r][c] != 0) { int g = w[r][c]; for (int j = 0; j < 2 * n; j++) w[r][j] ^= mul(g, w[c][j]); }
        }
        int[][] out = new int[n][n]; for (int i = 0; i < n; i++) System.arraycopy(w[i], n, out[i], 0, n); return out;
    }
    // Rebuild the data chunks listed in 'lost' from k surviving chunks (indexes 'have', contents 'shards').
    static byte[][] decode(int k, int m, int[] have, byte[][] shards, int[] lost) {
        int[][] a = new int[k][]; for (int i = 0; i < k; i++) a[i] = row(k, m, have[i]);
        int[][] ai = invert(a); byte[][] out = new byte[lost.length][shards[0].length];
        for (int i = 0; i < lost.length; i++) combine(ai[lost[i]], shards, out[i]);
        return out;
    }
    static int checkAll(int k, int m, Random r) {                         // every way of losing exactly m of the k+m chunks
        byte[][] data = new byte[k][1000]; for (byte[] d : data) r.nextBytes(d);
        byte[][] par = encode(k, m, data), all = new byte[k + m][]; for (int i = 0; i < k; i++) all[i] = data[i]; for (int i = 0; i < m; i++) all[k + i] = par[i];
        int patterns = 0;
        for (int mask = 0; mask < 1 << (k + m); mask++) {
            if (Integer.bitCount(mask) != m) continue;
            int[] have = new int[k]; int h = 0; List<Integer> lost = new ArrayList<>();
            for (int i = 0; i < k + m; i++) if ((mask >> i & 1) == 0) have[h++] = i; else if (i < k) lost.add(i);
            byte[][] sh = new byte[k][]; for (int i = 0; i < k; i++) sh[i] = all[have[i]];
            int[] l = lost.stream().mapToInt(Integer::intValue).toArray(); byte[][] got = decode(k, m, have, sh, l);
            for (int i = 0; i < l.length; i++) if (!Arrays.equals(got[i], data[l[i]])) throw new AssertionError("pattern " + mask);
            patterns++;
        }
        return patterns;
    }
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }

    public static void main(String[] args) {
        Random r = new Random(61);
        System.out.println("-- correctness: encode 1,000-byte chunks, then rebuild the lost data from every set of k survivors --");
        for (int[] km : new int[][]{{6, 3}, {10, 4}, {4, 2}}) System.out.printf("RS(%d,%d): all %,d patterns of %d lost chunks rebuilt exactly%n", km[0], km[1], checkAll(km[0], km[1], r), km[1]);
        int SIZE = 30_000_000; double mb = SIZE / 1e6;
        System.out.println("-- speed: 30 MB of data, median of 7 runs after 3 warm-ups, one thread --");
        System.out.println("scheme    | encode (extra copies or parity) | rebuild the most chunks it can lose");
        for (int[] km : new int[][]{{1, 2}, {10, 1}, {6, 3}, {10, 4}}) {
            int k = km[0], m = km[1]; byte[][] data = new byte[k][SIZE / k]; for (byte[] d : data) r.nextBytes(d);
            double[] enc = new double[7], dec = new double[7]; long sink = 0;
            for (int it = 0; it < 10; it++) {
                long t0 = System.nanoTime(); byte[][] p;
                if (k == 1) { p = new byte[m][]; for (int i = 0; i < m; i++) p[i] = data[0].clone(); }
                else p = encode(k, m, data);
                long t1 = System.nanoTime();
                byte[][] got;
                if (k == 1) got = new byte[][]{p[0].clone()};
                else {
                    int[] lost = new int[m], have = new int[k]; for (int i = 0; i < m; i++) lost[i] = i;
                    byte[][] sh = new byte[k][]; for (int i = 0; i < k; i++) { have[i] = m + i; sh[i] = have[i] < k ? data[have[i]] : p[have[i] - k]; }
                    got = decode(k, m, have, sh, lost);
                    for (int i = 0; i < m; i++) if (!Arrays.equals(got[i], data[i])) throw new AssertionError();
                }
                long t2 = System.nanoTime(); sink += p[0][7] + got[0][3];
                if (it >= 3) { enc[it - 3] = (t1 - t0) / 1e6; dec[it - 3] = (t2 - t1) / 1e6; }
            }
            String nm = k == 1 ? "3 copies" : k == 10 && m == 1 ? "RS(10,1)" : "RS(" + k + "," + m + ")";
            System.out.printf("%-9s | %7.1f ms = %,7.0f MB/s of data | %7.1f ms (%d chunk%s of %.1f MB)%s%n", nm, median(enc), mb / (median(enc) / 1000), median(dec), k == 1 ? 1 : m, (k == 1 ? 1 : m) == 1 ? "" : "s", mb / k, sink == 42 ? " " : "");   // printing sink keeps the JIT from dropping the work
        }
    }
}
```

Real output (JDK 21):

```text
-- correctness: encode 1,000-byte chunks, then rebuild the lost data from every set of k survivors --
RS(6,3): all 84 patterns of 3 lost chunks rebuilt exactly
RS(10,4): all 1,001 patterns of 4 lost chunks rebuilt exactly
RS(4,2): all 15 patterns of 2 lost chunks rebuilt exactly
-- speed: 30 MB of data, median of 7 runs after 3 warm-ups, one thread --
scheme    | encode (extra copies or parity) | rebuild the most chunks it can lose
3 copies  |    21.6 ms =   1,387 MB/s of data |     9.1 ms (1 chunk of 30.0 MB)
RS(10,1)  |    13.6 ms =   2,210 MB/s of data |    13.6 ms (1 chunk of 3.0 MB)
RS(6,3)   |    45.5 ms =     659 MB/s of data |    47.5 ms (3 chunks of 5.0 MB)
RS(10,4)  |    43.6 ms =     689 MB/s of data |    44.9 ms (4 chunks of 3.0 MB)
```

What 7 runs showed:
- **Any m lost chunks are rebuilt exactly:** all 84 patterns for RS(6,3), all 1,001 for RS(10,4) and all 15 for RS(4,2); the program compares every rebuilt byte and throws on a mismatch.
- **Encoding cost grows with m:** one parity chunk (RS(10,1), like RAID 5) took 10.9–13.6 ms for 30 MB (2,210–2,748 MB/s); RS(6,3) 36.2–45.5 ms (659–830 MB/s); RS(10,4) 43.1–51.0 ms (588–697 MB/s). Each parity chunk costs one table lookup per data byte, so RS(10,4) does 4 lookups a byte against 3 for RS(6,3); it was slower in 6 of 7 runs.
- **Rebuilding costs about the same as encoding:** 3 lost chunks of RS(6,3) took 37.6–47.5 ms and 4 of RS(10,4) 44.0–50.0 ms, each reading k surviving chunks (30 MB) to produce m × 3–5 MB.
- **Copies cost memory bandwidth here, network in real life:** making two extra copies took 18.6–21.7 ms in memory, but in a real cluster they are 2 × 30 MB more over the network and on disk, against 4 × 3 MB of parity for RS(10,4).
- **The CPU is not the bottleneck:** at 588–697 MB/s per core, a 32-core node would code several GB a second if it scales with cores (I only timed one thread), more than its disks and network card can move; production libraries (Intel's ISA-L, as I know it) use SIMD to go several times faster. The real cost of erasure coding is the k reads per repair and the extra round trips on a degraded read.

## 12. Deletes, garbage collection, versioning and lifecycle
> **In one line:** a delete removes a catalogue card; the space comes back later, when the night shift compacts extents.
>
> **Picture:** crossing out a catalogue entry now, and clearing the shelves at night.

- **Delete is a metadata operation:** without versioning, the row goes; with versioning, a delete marker is added and older versions stay.
- **Garbage collection:** extents are append-only, so freed bytes are holes. A background job finds extents mostly dead (by comparing metadata references with extent contents), copies the live objects to new extents and frees the old ones. It must never free bytes a committed row still references, so it works from a consistent snapshot of the metadata and waits out in-flight PUTs.
- **Abandoned multipart uploads** hold parts until aborted; a lifecycle rule should expire them.
- **Lifecycle:** after N days, move objects to a colder class (wider codes, cheaper disks or tape, slower first byte) or delete them.
- **Object lock and versioning** protect against the biggest real risk: someone or something deleting data on purpose or by mistake.

## 13. Failures
> **In one line:** something fails every day, so repair is a normal background job, and only correlated failures and bugs are emergencies.
>
> **Picture:** the night shift's incident book.

| Failure | What happens | Design answer |
|---|---|---|
| A disk fails | its chunks are missing | rebuild in parallel on many nodes from the other k chunks; degraded reads meanwhile |
| A chunk is silently corrupt | wrong bytes would be served | checksums per block on every read; scrubbing reads everything regularly |
| A server or rack fails | its chunks unavailable | one chunk per rack; rebuild only if it stays down past a timeout |
| A zone fails | a third of chunks unavailable | spread so each zone holds ≤ m chunks (section 9) |
| A metadata replica fails | its shard elects a new leader | consensus per shard; a few seconds of unavailability for that range |
| A PUT fails halfway | bytes without metadata | metadata committed last; garbage collection frees orphans |
| A bad deploy deletes data | real loss | staged deploys, versioning, delayed physical deletion, a second region |
| Repair storm after a big outage | repair traffic swamps the network | throttle repair, prioritise stripes with the fewest healthy chunks |

## 14. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the warehouse's tools.

- `Random(seed)`, `nextInt`, `nextDouble`, `nextBytes`: seeded placements, simulated failures and random chunk contents.
- `Math.log`, `Math.exp`, `Math.pow`, `Math.log10`, `Math.ceil`, `Math.sqrt`, `Math.floorMod`: failure rates, probabilities, nines, sizes, standard errors and the hash prefix.
- `ArrayList`, `List.of`, `subList`, `HashMap`, `HashSet`, `TreeSet`, `Collections.binarySearch`, `Collections.sort`, `Collections.max`: shard boundaries and contents, the shards hit per window, used disks or racks, and the shards a LIST reads.
- `stream().mapToInt(...).toArray()`: turning the list of lost chunks into an array.
- `Arrays.fill`, `Arrays.equals`, `Arrays.sort`, `System.arraycopy`, `byte[].clone()`: parity buffers, checking rebuilt chunks, medians, matrix copies and the copies scheme.
- `Integer.bitCount`: choosing erasure patterns with exactly m lost chunks.
- `System.nanoTime()`: elapsed time.

## 15. Common mistakes
> **In one line:** the design bugs that lose data or money.
>
> **Picture:** the warehouse's complaints box.

- Erasure-coding small objects one by one (14 times the space for 4 KB).
- Counting nines from independent failures and ignoring bursts, racks and zones.
- Choosing a code that can't survive a zone (14 chunks over 3 zones with m = 4).
- Writing metadata before the data is durable, or returning success before both are.
- Rebuilding a failed disk onto one spare (days of repair) instead of in parallel.
- Range partitions with time-ordered keys and no prefix: one hot shard.
- No checksums or scrubbing, so silent corruption is found only when needed.
- Freeing extent space without a consistent view of references.

## 16. Every-corner checklist
> **In one line:** questions to answer before calling the design done.
>
> **Picture:** the inspector's list for the warehouse.

- [ ] What scheme for small and large objects, and what overhead at rest?
- [ ] What durability, under which failure model, and with what repair time?
- [ ] Which failure domains, and how many chunks in each?
- [ ] What happens on a disk, rack and zone failure, and on a burst?
- [ ] How is metadata sharded, replicated and split, and how is LIST served?
- [ ] What makes PUT atomic and reads strongly consistent?
- [ ] How do multipart uploads, deletes and garbage collection work?
- [ ] How is data protected from bugs and people (versioning, a second region)?

## 17. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the warehouse manager explaining the rules.

1. **Replication or erasure coding?** Erasure coding at rest for large or packed data (1.4 times against 3, 53% fewer disks here); copies for small fresh writes and hot data, and where repair traffic must be low.
2. **How do you get 11 nines?** Tolerate several failures, repair fast and in parallel, place across racks and zones, checksum and scrub; with independent failures RS(10,4) gives 13.3 nines here, but bursts and bugs are what actually lose data.
3. **What does a zone outage cost?** Nothing, if every stripe has at most m chunks in each zone; RS(10,4) over 3 zones can't do that.
4. **Why separate metadata from data?** Different sizes and access patterns: metadata is small, hot and needs consensus; data is huge and needs only placement.
5. **How is a PUT atomic?** Write the data durably first, then commit one metadata row; failures leave only orphan bytes.
6. **Why is LIST slow or a hot spot?** It scans sorted metadata; hashed layouts make it scatter-gather, and time-ordered keys put every write on one shard.
7. **How do you store a billion 4 KB files?** Append them into large extents, code extents, keep an index of offsets.
8. **What does repair cost?** k reads per rebuilt chunk: 160 TB to rebuild one 16 TB disk with RS(10,4); throttle and prioritise it.

## 18. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the warehouse office.

- **Storage costs are too high.** Move cold data to wider codes and colder classes; check small-object overhead; expire old versions and abandoned uploads.
- **A batch of disks starts failing.** Find the batch by model and age, prioritise stripes with the fewest healthy chunks, migrate data off that batch proactively.
- **One customer's uploads are throttled.** Their keys start with a timestamp; add a hash prefix or spread over prefixes; check the shard's split.
- **Repair traffic slows user reads.** Throttle repair, but never below what keeps the repair time inside the durability budget.
- **A user deleted a bucket by mistake.** Versioning and delayed physical deletion; for the future, object lock and MFA delete.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has 3 estimates, 3 design questions with model answers and 6 Java problems on object storage; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-61-practice-problems.md](day-61-practice-problems.md).

Quick revision:
- Metadata (sharded, consensus) apart from data (extents of chunks).
- RS(k, m): (k + m) / k space, survives m, k reads per repair; pack small objects.
- Nines come from tolerance and fast parallel repair; bursts and bugs take them away.
- At most m chunks per failure domain; check the code fits the zones.
- Data durable first, metadata last; garbage-collect orphans.
- Range-partitioned metadata for LIST, with prefixes against hot time-ordered keys.
