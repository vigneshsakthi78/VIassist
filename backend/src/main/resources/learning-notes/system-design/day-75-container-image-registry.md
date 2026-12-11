# System Design Day 75: A Container Image Registry (the service behind `docker push` and `docker pull`, in the style of Docker Hub, Amazon ECR, GitHub Container Registry, Google Artifact Registry or Harbor: images as manifests that list content-addressed layers, blobs stored once per SHA-256 digest in object storage, tags as movable names for manifest digests, pull-through caches and peer-to-peer distribution for rollout storms, and garbage collection that must not delete a layer a push is about to reference; 100,000 CI builds and 1.2 million pulls a day; 18.8x dedup with reproducible layers but 5.8x when a layer is stamped with the build time; a garbage collector that failed 12 pushes with a 2-hour grace period until a HEAD check counted as a use; a pull storm that sent 254 copies of one layer to the origin without request coalescing and 1 with it)

**Goal:**
- Design a container registry: **push** images as layers (blobs) plus a manifest, **store** each blob once by its digest, **pull** by tag or digest, **serve** rollout storms of thousands of nodes, **replicate** across regions, and **clean up** unreferenced blobs safely.
- Know the trade-offs: dedup vs reproducible builds, tags vs digests, garbage collection safety vs storage, caches vs peer-to-peer, gzip CPU vs bytes on the wire, and one global registry vs regional mirrors.
- Ready for: "Design Docker Hub", "Design a container registry for our company", "Why do our deploys slow down when 5,000 nodes pull at once?", "How does a registry deduplicate layers?", "How do you garbage-collect blobs safely?", "Why should deploys use digests rather than tags?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real registry was involved: builds, pushes, pulls, delays and sizes are assumptions fed to arithmetic or to a simulation. What I say about the OCI distribution specification, Docker Hub, ECR, GHCR, Harbor, the open-source `distribution` registry, Dragonfly, Kraken, Spegel, eStargz, SOCI, Notation and cosign is as I know them.
- `RegistryEstimates` and `RegistrySim` print the same output every run: the same md5 on 6 runs (`e84161c1` and `b0fdbc56`), and the pasted outputs are a 7th.
- `RegistryBench` times the JDK's SHA-256, deflate and inflate on 64 MiB of text-like bytes; its figures are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`RegistrySim`):**
  - **Dedup:** 80 services on 4 base images and 5 language runtimes build 0 to 5 times a day for 30 days. Each image is 3 base layers, 2 runtime layers, a dependencies layer (changed in 5% of builds) and an application layer (new every build). A layer's digest is the real SHA-256 of a stand-in for its bytes, and a blob is stored once per digest. The same builds are run twice: with a reproducible dependencies layer and with one stamped with the build time.
  - **Garbage collection:** 72 hours of pushes, one a minute on average. Each push uploads 2 new layers, reuses 2 layers first uploaded by earlier pushes (after a HEAD check says they exist, or uploads them again if they don't), then puts its manifest a few seconds later, or 10 to 90 minutes later for 3% that stall. CI tags expire after 6 hours (5% are releases kept for good). Every 30 minutes the collector marks blobs referenced by live manifests and deletes the rest older than a grace period, measured either from the upload alone or from the last upload or HEAD check. A manifest whose blobs are missing is rejected, as a registry that checks references would do.
  - **Pull storm:** 2,000 nodes ask 4 cache nodes for the same 150 MB layer at random times within 10 seconds; a cache fill takes 1.25 s (50 ms plus 150 MB at 1 Gb/s). Three ways: every miss fetches from the origin; one fetch per cache node at a time (single-flight); single-flight with requests routed to a cache node by digest.
  - **Tags vs digests:** 200 nodes start a rollout at random times over 10 minutes; at minute 4 CI pushes a new image to the same tag.
  - **Uploads:** 2,000 uploads of a 500 MB layer over a link that drops on average every 300 MB (exponentially), sent in one request that restarts from 0, or in resumable chunks of 50 or 5 MB. The simulated mean is compared with the formula for the expected bytes sent.
- **What I changed after a run:**
  - **The pull storm's "longest wait for the first byte" was 1.25 s in all three modes**, the fill time, so it said nothing. I replaced it with the most origin fetches running at once.
  - **I first printed only how many pushes failed.** To say why, not guess, I split the failures into pushes missing one of their own new layers and pushes missing only a reused one, and counted the manifests that came 15, 60 or 120 minutes after their uploads.
- **What the runs showed:**
  - **Sizing:** 100,000 builds a day pushing 60 MB of new layers each are 6.0 TB a day in; 1,200,000 pulls of 80 MB are 96.0 TB a day out, 16 times more. A rollout of one 150 MB layer to 5,000 nodes in 2 minutes needs 50 Gb/s from a single origin, or 450 MB from the origin with a pull-through cache in each of 3 zones. CI images kept 14 days plus releases kept 2 years need 171.6 TB; keeping everything for 2 years, 4,380 TB.
  - **Dedup:** 6,076 manifests would be 2.39 TB stored whole; with reproducible layers they were 0.13 TB, 18.8x less, and each build pushed 20.9 MB. With the dependencies layer stamped with the build time, 0.41 TB (5.8x) and 67.4 MB a build. One changed byte, a file's modification time, gives a completely different digest.
  - **Garbage collection:**
    - With no grace period, 244 of 4,306 pushes failed.
    - With a grace period measured from the upload, 79, 31 and 12 failed at 15, 60 and 120 minutes. At 120 minutes all 12 were missing only a reused layer: unreferenced, more than 2 hours old, and deleted between the push's HEAD check and its manifest.
    - Counting a HEAD check as a use removed every such failure: 72, 21 and 0. The rest were stalled pushes whose own new layers outlived the grace period: 72 of the 99 manifests more than 15 minutes late, 21 of the 36 more than an hour late.
  - **Pull storm:** without coalescing the cache sent 254 fetches (38.1 GB) to the origin, at most 252 at once; single-flight per cache node, 4; routed by digest, 1.
  - **Tags:** deploying by tag left 91 nodes on the old image and 109 on the new one; by digest, all 200 ran the tested image.
  - **Uploads:** one request that restarts from 0 sent 1,280 MB per 500 MB layer (formula 1,288), 2.56 times the layer; 5 MB resumable chunks sent 504 MB (formula 504).
  - **Timed:** SHA-256 ran at 1,664–1,751 MB/s, deflate (the compression inside gzip) at 53–55 MB/s and inflate at 257–264 MB/s; for a 150 MB layer that is 86–90 ms to verify, 2.7–2.8 s to compress and 0.57–0.58 s to decompress.
- It builds on Day 15 (file storage), Day 33 (CDN), Day 49 (distributed cache), Day 54 (cluster scheduler), Day 61 (object storage) and Day 68 (continuous deployment).

---

## 1. The problem
> **In one line:** store millions of images that are mostly the same bytes, accept pushes from CI all day, and serve the same new layer to thousands of machines at once.
>
> **Picture:** a warehouse of flat-pack furniture where every kit lists its parts by part number; shared parts sit on one shelf, and on launch day every store in the country orders the same new kit within two minutes.

An image is not one file. It is a **manifest**, a small JSON document listing a config blob and an ordered list of **layers** (tar archives, usually gzip-compressed), each named by the SHA-256 of its bytes. Two images built on the same base share those base layers byte for byte, so a registry that stores blobs by digest stores them once. That one rule shapes the whole design: uploads skip layers the registry already has, pulls skip layers the node already has, any cache can hold any blob forever because a digest's content never changes, and the hard parts move elsewhere. Those parts are tags (the only mutable names), garbage collection (deciding that a shared blob is truly unused), and the read storms of deployments.

## 2. Key definitions
> **In one line:** the vocabulary of images and registries.
>
> **Picture:** the part numbers, kit lists and shelf labels of the warehouse.

- **Blob:** any content stored by digest: a layer, or an image's config JSON.
- **Digest:** `sha256:` plus the hex SHA-256 of the bytes; the blob's name and its integrity check at once.
- **Layer:** a tar archive of file changes, usually gzip-compressed; the digest is of the compressed bytes, as I know it, so the same files compressed differently are different blobs.
- **Manifest:** JSON listing the config digest and the layer digests with their sizes and media types; itself addressed by its digest.
- **Image index (manifest list):** a manifest of manifests, one per platform (`linux/amd64`, `linux/arm64`).
- **Repository:** a named collection of manifests, such as `team/payments-api`.
- **Tag:** a mutable name in a repository pointing to a manifest digest, such as `:1.4.2` or `:latest`.
- **Pull-through cache (mirror):** a registry that serves blobs and fetches misses from an upstream registry.
- **Mount:** linking a blob that already exists in one repository into another without uploading it again.
- **Garbage collection (GC):** deleting blobs that no live manifest references; **mark** what is referenced, **sweep** the rest.
- **Grace period:** a minimum age before an unreferenced blob may be swept, to protect pushes in flight.

## 3. Step 1: requirements
> **In one line:** pushes from every CI pipeline, pulls from every machine, and a deploy of thousands of nodes that doesn't wait on the registry.
>
> **Picture:** the warehouse's service promises.

- **Functional:** push and pull images by the OCI distribution API; repositories with permissions; tags (mutable or immutable per repository); multi-platform indexes; cross-repository mounts; deletion and retention policies; vulnerability scan results and signatures attached to images; replication to other regions; pull-through caching of public registries.
- **Non-functional (assumed):** 100,000 pushes and 1.2 million pulls a day; a manifest read under 50 ms; blob downloads limited by the client's network, not by the registry; a rollout of 5,000 nodes in 2 minutes; 99.95% availability for pulls (a registry outage stops deploys and autoscaling); no pushed image ever loses a layer.
- **Out of scope:** building images (CI), the scanner itself, and the cluster scheduler that decides where images run (Day 54).

## 4. Step 2: estimates
> **In one line:** bytes in from CI, bytes out to the fleet, a rollout storm, storage with retention, and metadata.
>
> **Picture:** the warehouse's back-of-envelope ledger.

```java
public class RegistryEstimates {                                                // back-of-envelope sizing for a company-wide container registry; every input is an assumption
    static final double MB = 1e6, GB = 1e9, TB = 1e12;
    public static void main(String[] a) {
        System.out.println("1. pushes from CI");
        long builds = 100_000; double newLayerMB = 60, manifestKB = 2;               // per build: on average 60 MB of new layers (the rest already exist), one 2 KB manifest
        double inTB = builds * newLayerMB * MB / TB, avgMBs = builds * newLayerMB / 86_400.0;
        System.out.printf("   %,d builds a day x %.0f MB of new layers = %.1f TB a day in; average %.1f MB/s, peak (x3) %.1f MB/s = %.2f Gb/s%n", builds, newLayerMB, inTB, avgMBs, avgMBs * 3, avgMBs * 3 * 8 / 1000);
        System.out.printf("   blob existence checks: 8 layers per push, %,d HEAD requests a day = %.1f a second on average%n", builds * 8, builds * 8 / 86_400.0);

        System.out.println("2. pulls from the fleet");
        long nodes = 30_000, pullsPerNode = 40; double pullMB = 80, reqPerPull = 10; // a pull fetches only the layers a node lacks: 80 MB on average; 1 to 2 manifest requests + ~8 blob requests
        long pulls = nodes * pullsPerNode; double outTB = pulls * pullMB * MB / TB, outGBs = outTB * 1000 / 86_400.0;
        System.out.printf("   %,d nodes x %d pulls = %,d pulls a day x %.0f MB = %.1f TB a day out; average %.2f GB/s = %.1f Gb/s, peak (x5) %.1f Gb/s%n", nodes, pullsPerNode, pulls, pullMB, outTB, outGBs, outGBs * 8, outGBs * 8 * 5);
        System.out.printf("   requests: %,.0f a day = %.0f a second on average, %.0f at peak; reads outnumber writes %.0f to 1 in bytes%n", pulls * reqPerPull, pulls * reqPerPull / 86_400.0, pulls * reqPerPull / 86_400.0 * 5, outTB / inTB);

        System.out.println("3. a rollout storm");
        long fleet = 5_000; double layerMB = 150, window = 120;                     // one service's new 150 MB layer to 5,000 nodes within 2 minutes
        double direct = fleet * layerMB * MB, perAz = direct / 3;
        System.out.printf("   all from the origin: %,d x %.0f MB = %.0f GB in %.0f s = %.0f Gb/s%n", fleet, layerMB, direct / GB, window, direct * 8 / GB / window);
        System.out.printf("   through a pull-through cache in each of 3 zones: origin sends %.0f MB; each zone's cache sends %.0f GB = %.1f Gb/s, %d cache nodes at 10 Gb/s%n", 3 * layerMB, perAz / GB, perAz * 8 / GB / window, (int) Math.ceil(perAz * 8 / GB / window / 10));
        System.out.printf("   peer-to-peer (each node that has it serves others): the origin sends about one copy, %.0f MB, and every node uploads about as much as it downloads%n", layerMB);

        System.out.println("4. storage");
        double ciDays = 14, releaseShare = 0.02, releaseDays = 730;                  // CI images kept 14 days; 2% are releases kept 2 years
        double ci = builds * newLayerMB * MB * ciDays / TB, rel = builds * releaseShare * newLayerMB * MB * releaseDays / TB, all = builds * newLayerMB * MB * releaseDays / TB;
        System.out.printf("   CI images, 14 days: %.1f TB; releases, 2 years: %.1f TB; total %.1f TB (object storage replicates it); keeping everything for 2 years: %,.0f TB%n", ci, rel, ci + rel, all);
        double logicalMB = 600;                                                     // a typical image is 600 MB; only 60 MB of each build is new
        System.out.printf("   if every image were stored whole: %.0f MB per build instead of %.0f, %.0fx more%n", logicalMB, newLayerMB, logicalMB / newLayerMB);

        System.out.println("5. metadata");
        double manifests = builds * ciDays + builds * releaseShare * releaseDays, rowB = 2_000 + 8 * 100;   // manifest JSON + 8 blob references
        System.out.printf("   %,.0f manifests x %,.0f B = %.1f GB in the database; tags and blob references fit one database cluster%n", manifests, rowB, manifests * rowB / GB);
        System.out.printf("   garbage collection marks by reading every manifest: %.1f GB; at 200 MB/s that is %.0f s%n", manifests * manifestKB * 1000 / GB, manifests * manifestKB * 1000 / (200 * MB));
    }
}
```

Real output (JDK 21):

```text
1. pushes from CI
   100,000 builds a day x 60 MB of new layers = 6.0 TB a day in; average 69.4 MB/s, peak (x3) 208.3 MB/s = 1.67 Gb/s
   blob existence checks: 8 layers per push, 800,000 HEAD requests a day = 9.3 a second on average
2. pulls from the fleet
   30,000 nodes x 40 pulls = 1,200,000 pulls a day x 80 MB = 96.0 TB a day out; average 1.11 GB/s = 8.9 Gb/s, peak (x5) 44.4 Gb/s
   requests: 12,000,000 a day = 139 a second on average, 694 at peak; reads outnumber writes 16 to 1 in bytes
3. a rollout storm
   all from the origin: 5,000 x 150 MB = 750 GB in 120 s = 50 Gb/s
   through a pull-through cache in each of 3 zones: origin sends 450 MB; each zone's cache sends 250 GB = 16.7 Gb/s, 2 cache nodes at 10 Gb/s
   peer-to-peer (each node that has it serves others): the origin sends about one copy, 150 MB, and every node uploads about as much as it downloads
4. storage
   CI images, 14 days: 84.0 TB; releases, 2 years: 87.6 TB; total 171.6 TB (object storage replicates it); keeping everything for 2 years: 4,380 TB
   if every image were stored whole: 600 MB per build instead of 60, 10x more
5. metadata
   2,860,000 manifests x 2,800 B = 8.0 GB in the database; tags and blob references fit one database cluster
   garbage collection marks by reading every manifest: 5.7 GB; at 200 MB/s that is 29 s
```

- **Reads dominate:** 96.0 TB a day out against 6.0 TB in, 16 to 1, and pulls arrive in bursts with deploys. Design for egress first.
- **A rollout is the peak:** one 150 MB layer to 5,000 nodes in 2 minutes is 50 Gb/s from one origin. A cache in each of 3 zones cuts the origin to 450 MB, but each zone's cache still sends 16.7 Gb/s, so 2 cache nodes at 10 Gb/s per zone. Peer-to-peer distribution leaves the origin at about one copy.
- **Dedup is the storage budget:** storing each build whole would be 600 MB instead of 60 MB, 10x more. Retention is the other lever: 171.6 TB with a 14-day CI policy, 4,380 TB if everything is kept for 2 years.
- **Metadata is small:** 2,860,000 manifests are 8.0 GB, one database cluster. The blob bytes go to object storage (Day 61).

## 5. Step 3: the API
> **In one line:** the OCI distribution API: check, upload and fetch blobs by digest; put and get manifests by tag or digest.
>
> **Picture:** the warehouse's order desk: "do you have part X?", "here is part X", "here is kit list Y", "send me kit list Y".

As I know the OCI distribution specification:
```text
HEAD /v2/<name>/blobs/<digest>                       -> 200 (exists) or 404
POST /v2/<name>/blobs/uploads/                       -> 202, Location: an upload session URL
     ?mount=<digest>&from=<other repo>               -> 201 if the blob can be linked without uploading
PATCH <session URL>   (a chunk, Content-Range)       -> 202, Range: bytes received so far
PUT   <session URL>?digest=<digest>  (last chunk)    -> 201; the registry hashes what it got and rejects a mismatch
PUT  /v2/<name>/manifests/<tag or digest>            -> 201; rejected if a referenced blob is missing
GET  /v2/<name>/manifests/<tag or digest>            -> the manifest (Docker-Content-Digest header)
GET  /v2/<name>/blobs/<digest>                       -> the bytes, often a 307 redirect to object storage or a CDN
GET  /v2/<name>/tags/list                            -> tags
DELETE /v2/<name>/manifests/<digest>                 -> untag and allow GC
GET  /v2/<name>/referrers/<digest>                   -> signatures, scan reports and other artifacts attached to an image
```
- **Push order:** layers and config first (HEAD each, upload only the missing ones), manifest last. A manifest is the commit; its PUT makes the image visible.
- **Pull order:** resolve the tag to a manifest digest, fetch the manifest, then the layers the node doesn't have, in parallel, verifying each digest.
- **Auth:** a token service issues short-lived bearer tokens scoped to `repository:<name>:pull,push`.

## 6. Step 4: the data model
> **In one line:** blobs in object storage by digest; repositories, tags, manifests and blob links in a database.
>
> **Picture:** one big shelf of parts by part number, and a ledger of which kit lists and which stores use which parts.

- **Blob store:** object storage keyed by digest, e.g. `blobs/sha256/ab/abcdef...`; written once and never modified; no repository in the key, so a blob is stored once across all repositories.
- **`repository(id, name, settings: immutable tags, retention policy)`.**
- **`manifest(repo_id, digest, media_type, size, json, pushed_at)`.**
- **`tag(repo_id, name, manifest_digest, updated_at)`**, with tag history if tags are mutable, for audit and rollback.
- **`manifest_blob(repo_id, manifest_digest, blob_digest)`:** the references GC marks from.
- **`repo_blob(repo_id, blob_digest, linked_at, last_seen)`:** a repository may serve a blob only if it is linked to it, so a digest alone doesn't grant access to another team's layer. `last_seen` is updated on upload, mount and HEAD (section 9).
- **`upload(session_id, repo_id, offset, started_at)`:** resumable upload state; the bytes go to a temporary object or a multipart upload.

## 7. Step 5: the high-level design
> **In one line:** stateless API nodes in front of object storage and a metadata database, with caches and peer-to-peer distribution near the nodes that pull.
>
> **Picture:** a central warehouse, regional depots that keep popular parts, and stores that lend parts to each other on launch day.

```text
CI --push--> [load balancer] -> [registry API nodes] -> [metadata DB (repos, tags, manifests, links)]
                                     |   \--> [token/auth service]
                                     v
                              [object storage: blobs by digest]  <-- [GC: mark from manifests, sweep with grace]
                                     |
                         307 redirect to object storage or CDN
                                     |
   region / zone: [pull-through cache cluster, routed by digest, single-flight]  <-- [replication to other regions]
                                     |
             nodes: containerd with a local layer store; optional P2P agents (Dragonfly / Kraken / Spegel)
```
- **API nodes** are stateless: they check tokens, read and write metadata, verify digests, and redirect blob GETs to object storage or a CDN so the bytes don't pass through them.
- **Uploads** stream to object storage while the API node hashes them; the final PUT compares the hash with the claimed digest.
- **Caches** near the fleet hold blobs forever (they are immutable) and only manifests by tag need revalidation.
- **Replication** copies manifests and their blobs to other regions, either pushed on every manifest PUT or pulled on first use.

## 8. Deep dive: content addressing and dedup
> **In one line:** a blob's name is the hash of its bytes, so identical layers are stored, uploaded and downloaded once, but only if builds produce identical bytes.
>
> **Picture:** two kits that both need bolt #4471 share the same box on the shelf, unless the factory stamps the date on every bolt.

```java
import java.nio.charset.StandardCharsets; import java.security.*; import java.util.*;
public class RegistrySim {                                                      // a container registry's rules, simulated: digests, dedup, GC races, pull storms, tags, resumable uploads
    static final MessageDigest SHA; static { try { SHA = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new RuntimeException(e); } }
    static String digest(String content) {                                      // content addressing: the name of a blob is the SHA-256 of its bytes
        byte[] h = SHA.digest(content.getBytes(StandardCharsets.UTF_8)); StringBuilder sb = new StringBuilder("sha256:");
        for (byte b : h) sb.append(String.format("%02x", b)); return sb.toString();
    }
    public static void main(String[] a) { dedup(); gc(); storm(); tags(); uploads(); }

    // 1. dedup: 80 services on 4 bases and 5 runtimes, 30 days of builds; a layer is stored once per distinct digest
    static void dedup() {
        System.out.println("1. content addressing and dedup");
        String x = digest("layer bytes; file app.jar mtime=1700000000"), y = digest("layer bytes; file app.jar mtime=1700000001");
        System.out.printf("   one changed byte (a file's mtime) in a layer: %s... vs %s...%n", x.substring(0, 23), y.substring(0, 23));
        for (boolean stamped : new boolean[]{false, true}) {
            Random r = new Random(75); long[][] base = new long[4][3], rt = new long[5][2];
            for (long[] b : base) for (int i = 0; i < 3; i++) b[i] = (20 + r.nextInt(61)) * 1_000_000L;
            for (long[] b : rt) for (int i = 0; i < 2; i++) b[i] = (30 + r.nextInt(91)) * 1_000_000L;
            Map<String, Long> blobs = new HashMap<>(); long logical = 0, manifests = 0, pushed = 0;
            int S = 80; int[] sb = new int[S], sr = new int[S], depsV = new int[S]; long[] depsSize = new long[S];
            for (int s = 0; s < S; s++) { sb[s] = r.nextInt(4); sr[s] = r.nextInt(5); depsSize[s] = (20 + r.nextInt(61)) * 1_000_000L; }
            int build = 0;
            for (int day = 0; day < 30; day++) for (int s = 0; s < S; s++) for (int k = r.nextInt(6); k > 0; k--) {
                build++; if (r.nextDouble() < 0.05) depsV[s]++;
                long app = (5 + r.nextInt(26)) * 1_000_000L;
                List<String> ls = new ArrayList<>(); List<Long> sz = new ArrayList<>();
                for (int i = 0; i < 3; i++) { ls.add(digest("base " + sb[s] + " layer " + i)); sz.add(base[sb[s]][i]); }
                for (int i = 0; i < 2; i++) { ls.add(digest("runtime " + sr[s] + " layer " + i)); sz.add(rt[sr[s]][i]); }
                ls.add(digest("deps of " + s + " v" + depsV[s] + (stamped ? " built at " + build : ""))); sz.add(depsSize[s]);
                ls.add(digest("app of " + s + " build " + build)); sz.add(app);
                for (int i = 0; i < ls.size(); i++) { logical += sz.get(i); if (blobs.putIfAbsent(ls.get(i), sz.get(i)) == null) pushed += sz.get(i); }
                manifests++;
            }
            long unique = blobs.values().stream().mapToLong(Long::longValue).sum();
            System.out.printf("   %s: %,d manifests, %.2f TB if stored whole, %,d distinct layers %.2f TB stored, %.1fx dedup, %.1f MB pushed per build%n",
                stamped ? "deps layer stamped with the build time" : "reproducible deps layer               ", manifests, logical / 1e12, blobs.size(), unique / 1e12, (double) logical / unique, pushed / 1e6 / manifests);
        }
    }

    // 2. GC: mark blobs referenced by live manifests, sweep the rest older than a grace period, while pushes are in flight
    record Push(double t, double manifestAt, int[] shared, boolean release) {}
    static void gc() {
        System.out.println("2. garbage collection while pushes are in flight (72 hours, a push a minute, GC every 30 minutes)");
        Random r = new Random(7502); List<Push> pushes = new ArrayList<>(); double t = 0;
        while (true) {
            t += -Math.log(1 - r.nextDouble()) * 60; if (t > 72 * 3600) break;
            double d = r.nextDouble() < 0.03 ? 600 + r.nextDouble() * 4800 : 5 - Math.log(1 - r.nextDouble()) * 60;   // 3% stall 10 to 90 minutes
            int[] sh = new int[2]; int i = pushes.size();
            for (int j = 0; j < 2; j++) sh[j] = i < 50 ? -1 : 2 * (int) (r.nextDouble() * i) + r.nextInt(2);   // reuse a layer first uploaded by an earlier push
            pushes.add(new Push(t, t + d, sh, r.nextDouble() < 0.05));
        }
        System.out.printf("   %,d pushes; each uploads 2 new layers and reuses 2 that already exist (if they still do)%n", pushes.size());
        System.out.printf("   manifests more than 15 / 60 / 120 minutes after the layer uploads: %d / %d / %d%n", pushes.stream().filter(p -> p.manifestAt() - p.t() > 900).count(), pushes.stream().filter(p -> p.manifestAt() - p.t() > 3600).count(), pushes.stream().filter(p -> p.manifestAt() - p.t() > 7200).count());
        for (boolean touch : new boolean[]{false, true}) for (int grace : new int[]{0, 900, 3600, 7200}) {
            int nb = 2 * pushes.size(); double[] stamp = new double[nb]; boolean[] exists = new boolean[nb]; Arrays.fill(stamp, -1);
            // events: push starts (blob uploads and HEAD checks), manifest PUTs, GC runs
            PriorityQueue<double[]> ev = new PriorityQueue<>((p, q) -> p[0] != q[0] ? Double.compare(p[0], q[0]) : Double.compare(p[1], q[1]));
            for (int i = 0; i < pushes.size(); i++) { ev.add(new double[]{pushes.get(i).t(), 0, i}); ev.add(new double[]{pushes.get(i).manifestAt(), 1, i}); }
            for (double g = 1800; g <= 75 * 3600; g += 1800) ev.add(new double[]{g, 2, -1});
            List<int[]> live = new ArrayList<>(); List<Double> liveUntil = new ArrayList<>();
            int failed = 0, failedOwn = 0, reup = 0, deleted = 0;
            while (!ev.isEmpty()) {
                double[] e = ev.poll(); double now = e[0]; int i = (int) e[2];
                if (e[1] == 0) {
                    Push p = pushes.get(i);
                    for (int j = 0; j < 2; j++) { exists[2 * i + j] = true; stamp[2 * i + j] = now; }
                    for (int b : p.shared()) if (b >= 0 && b < 2 * i) {
                        if (!exists[b]) { exists[b] = true; stamp[b] = now; reup++; }      // HEAD said missing: upload it again
                        else if (touch) stamp[b] = now;                                    // HEAD said present: count the check as a use
                    }
                } else if (e[1] == 1) {
                    Push p = pushes.get(i); List<Integer> refs = new ArrayList<>(List.of(2 * i, 2 * i + 1));
                    for (int b : p.shared()) if (b >= 0 && b < 2 * i) refs.add(b);
                    boolean ok = refs.stream().allMatch(b -> exists[b]);
                    if (!ok) { failed++; if (!exists[2 * i] || !exists[2 * i + 1]) failedOwn++; continue; }                                        // the registry checks every referenced blob: the push fails
                    live.add(refs.stream().mapToInt(Integer::intValue).toArray()); liveUntil.add(p.release() ? Double.MAX_VALUE : now + 6 * 3600);   // CI tags expire after 6 hours
                } else {
                    boolean[] mark = new boolean[nb];
                    for (int k = 0; k < live.size(); k++) if (liveUntil.get(k) > now) for (int b : live.get(k)) mark[b] = true;
                    for (int b = 0; b < nb; b++) if (exists[b] && !mark[b] && now - stamp[b] > grace) { exists[b] = false; deleted++; }
                }
            }
            System.out.printf("   grace %3d min, age from %s: %,4d pushes failed (%,3d missing their own new layer, %,3d only a reused one), %,5d layers uploaded again, %,6d blobs deleted%n", grace / 60, touch ? "last upload or check" : "upload only         ", failed, failedOwn, failed - failedOwn, reup, deleted);
        }
    }

    // 3. a pull storm through a pull-through cache: 2,000 nodes ask for the same 150 MB layer within 10 seconds
    static void storm() {
        System.out.println("3. a pull storm: 2,000 nodes, one new 150 MB layer, requests spread over 10 s, a cache fill takes 1.25 s");
        Random r = new Random(7503); double[] at = new double[2000]; int[] node = new int[2000];
        for (int i = 0; i < 2000; i++) { at[i] = r.nextDouble() * 10; node[i] = r.nextInt(4); }
        Integer[] ord = new Integer[2000]; for (int i = 0; i < 2000; i++) ord[i] = i; Arrays.sort(ord, Comparator.comparingDouble(i -> at[i]));
        double fill = 0.05 + 150 / 125.0;
        for (int mode = 0; mode < 3; mode++) {                                      // 0: every miss fetches; 1: single-flight per cache node, random routing; 2: single-flight, routed by digest
            double[] readyAt = new double[4]; Arrays.fill(readyAt, Double.MAX_VALUE); int fetches = 0, most = 0; List<Double> ends = new ArrayList<>();
            for (int i : ord) {
                int c = mode == 2 ? 0 : node[i]; double done;
                if (readyAt[c] <= at[i]) done = at[i];
                else if (mode == 0 || readyAt[c] == Double.MAX_VALUE) { fetches++; done = at[i] + fill; readyAt[c] = Math.min(readyAt[c], done); final double now = at[i]; ends.removeIf(z -> z <= now); ends.add(done); most = Math.max(most, ends.size()); }
                else done = readyAt[c];                                             // wait for the fill already running
            }
            System.out.printf("   %s: %,4d origin fetches, %,5.1f GB from the origin, at most %,3d fetches at once%n",
                new String[]{"no coalescing, 4 cache nodes       ", "single-flight, random cache node   ", "single-flight, cache node by digest"}[mode], fetches, fetches * 0.15, most);
        }
    }

    // 4. deploying by tag vs by digest while CI moves the tag
    static void tags() {
        System.out.println("4. a rollout to 200 nodes over 10 minutes; at minute 4 CI pushes a new image to the same tag");
        Random r = new Random(7504); int v2 = 0;
        for (int i = 0; i < 200; i++) if (r.nextDouble() * 600 >= 240) v2++;
        System.out.printf("   by tag: %d nodes run the old image and %d the new one; by digest: 200 run the image that was tested%n", 200 - v2, v2);
    }

    // 5. a 500 MB layer over a link that drops on average every 300 MB: restart from 0 vs resume 5 MB chunks
    static void uploads() {
        System.out.println("5. uploading a 500 MB layer over a link that drops on average every 300 MB (2,000 uploads each)");
        double S = 500, M = 300;
        for (double chunk : new double[]{500, 50, 5}) {
            Random r = new Random(7505); double total = 0;
            for (int u = 0; u < 2000; u++) {
                double left = S;
                while (left > 0) {                                                  // send the next chunk; a drop loses that chunk's partial bytes
                    double c = Math.min(chunk, left), drop = -Math.log(1 - r.nextDouble()) * M;
                    if (drop >= c) { total += c; left -= c; } else total += drop;
                }
            }
            double n = Math.floor(S / chunk), rem = S - n * chunk;
            double expect = n * M * (Math.exp(chunk / M) - 1) + (rem > 0 ? M * (Math.exp(rem / M) - 1) : 0);
            System.out.printf("   %s: %,.0f MB sent per upload (formula %,.0f MB), %.2fx the layer%n", chunk == S ? "one request, restart from 0  " : String.format("resumable %3.0f MB chunks     ", chunk), total / 2000, expect, total / 2000 / S);
        }
    }
}
```

Real output (JDK 21):

```text
1. content addressing and dedup
   one changed byte (a file's mtime) in a layer: sha256:10863afd4532ff4b... vs sha256:833e6467f569bb22...
   reproducible deps layer               : 6,076 manifests, 2.39 TB if stored whole, 6,477 distinct layers 0.13 TB stored, 18.8x dedup, 20.9 MB pushed per build
   deps layer stamped with the build time: 6,076 manifests, 2.39 TB if stored whole, 12,174 distinct layers 0.41 TB stored, 5.8x dedup, 67.4 MB pushed per build
2. garbage collection while pushes are in flight (72 hours, a push a minute, GC every 30 minutes)
   4,306 pushes; each uploads 2 new layers and reuses 2 that already exist (if they still do)
   manifests more than 15 / 60 / 120 minutes after the layer uploads: 99 / 36 / 0
   grace   0 min, age from upload only         :  244 pushes failed (244 missing their own new layer,   0 only a reused one), 4,609 layers uploaded again, 11,837 blobs deleted
   grace  15 min, age from upload only         :   79 pushes failed ( 72 missing their own new layer,   7 only a reused one), 4,473 layers uploaded again, 11,659 blobs deleted
   grace  60 min, age from upload only         :   31 pushes failed ( 21 missing their own new layer,  10 only a reused one), 4,429 layers uploaded again, 11,600 blobs deleted
   grace 120 min, age from upload only         :   12 pushes failed (  0 missing their own new layer,  12 only a reused one), 4,414 layers uploaded again, 11,579 blobs deleted
   grace   0 min, age from last upload or check:  244 pushes failed (244 missing their own new layer,   0 only a reused one), 4,609 layers uploaded again, 11,837 blobs deleted
   grace  15 min, age from last upload or check:   72 pushes failed ( 72 missing their own new layer,   0 only a reused one), 4,461 layers uploaded again, 11,639 blobs deleted
   grace  60 min, age from last upload or check:   21 pushes failed ( 21 missing their own new layer,   0 only a reused one), 4,418 layers uploaded again, 11,581 blobs deleted
   grace 120 min, age from last upload or check:    0 pushes failed (  0 missing their own new layer,   0 only a reused one), 4,403 layers uploaded again, 11,560 blobs deleted
3. a pull storm: 2,000 nodes, one new 150 MB layer, requests spread over 10 s, a cache fill takes 1.25 s
   no coalescing, 4 cache nodes       :  254 origin fetches,  38.1 GB from the origin, at most 252 fetches at once
   single-flight, random cache node   :    4 origin fetches,   0.6 GB from the origin, at most   4 fetches at once
   single-flight, cache node by digest:    1 origin fetches,   0.2 GB from the origin, at most   1 fetches at once
4. a rollout to 200 nodes over 10 minutes; at minute 4 CI pushes a new image to the same tag
   by tag: 91 nodes run the old image and 109 the new one; by digest: 200 run the image that was tested
5. uploading a 500 MB layer over a link that drops on average every 300 MB (2,000 uploads each)
   one request, restart from 0  : 1,280 MB sent per upload (formula 1,288 MB), 2.56x the layer
   resumable  50 MB chunks     : 543 MB sent per upload (formula 544 MB), 1.09x the layer
   resumable   5 MB chunks     : 504 MB sent per upload (formula 504 MB), 1.01x the layer
```

- **One changed byte changes everything:** two stand-ins for a layer that differ only in a file's modification time gave `sha256:10863afd4532ff4b...` and `sha256:833e6467f569bb22...`. The registry can't know they hold the same program.
- **Dedup with reproducible layers:** 6,076 manifests would be 2.39 TB stored whole; as 6,477 distinct layers they are 0.13 TB, 18.8x less, and a build pushed 20.9 MB on average (mostly its application layer).
- **Dedup with a time-stamped dependencies layer:** the same builds made 12,174 distinct layers, 0.41 TB (5.8x), and pushed 67.4 MB a build, 3.2 times more. In real builds the stamp is often a file's modification time, a timestamp in a generated file, or a layer that runs `apt-get update`. Reproducible-build settings fix it: as I know them, `SOURCE_DATE_EPOCH`, BuildKit's `rewrite-timestamp`, Jib and ko.
- **Layer order matters too,** as I know Docker's build cache: a Dockerfile that copies the application before installing dependencies rebuilds the dependencies layer on every code change, with the same effect.
- **Integrity for free:** every client verifies each blob's SHA-256, so a corrupted cache, disk or mirror is detected on pull.

## 9. Deep dive: garbage collection
> **In one line:** mark everything live manifests reference, sweep the rest, and never sweep a blob that a push in flight may still reference: protect it by the time it was last uploaded or checked, not only by its upload time.
>
> **Picture:** clearing the shelf of parts no kit lists, without throwing away the parts a kit designer just confirmed are in stock.

- **Why GC is hard here:** a push uploads blobs first and the manifest last, so between the two, new blobs are referenced by nothing. And a push skips any blob that HEAD says exists, so it relies on that blob still existing when its manifest arrives.
- **No grace period:** 244 of 4,306 pushes failed, every one missing one of its own new layers, swept before its manifest arrived.
- **A grace period measured from the upload:** 79 at 15 minutes, 31 at 60 and 12 at 120. At 120 minutes no push was missing its own new layer (no manifest came more than 120 minutes after its uploads), but all 12 were missing a reused layer. Each was an unreferenced blob uploaded more than 2 hours earlier: HEAD told the push it existed, so the push didn't upload it, and a sweep deleted it before the manifest arrived. A grace period on upload time can't protect a blob that is old.
- **Counting a HEAD check as a use** (updating `last_seen`): 72, 21 and 0 failures. Every remaining failure was a stalled push whose own new layers were older than the grace period: 72 of the 99 manifests more than 15 minutes late, 21 of the 36 more than an hour late. A late manifest is a necessary condition, not a sufficient one: a sweep must run in the gap.
- **A failure here is safe:** the registry rejected the manifest, so CI retries the push. A registry that doesn't check references would accept it and serve an image that can't be pulled.
- **Production practice, as I know it:** the open-source `distribution` registry's offline garbage collector expects the registry to be read-only or stopped; Harbor runs GC as a scheduled job; large registries keep reference counts or link tables (`repo_blob`) in the database, use a grace period of hours to days, delete in batches, and sometimes soft-delete for a while so a mistake can be undone.
- **Retention policies decide what is live:** untagged manifests older than N days, all but the last K tags matching `ci-*`, never `release-*`.

## 10. Deep dive: pull storms and distribution
> **In one line:** a new layer requested by thousands of nodes at once must be fetched from upstream once per cache, not once per request, and beyond that the nodes can serve each other.
>
> **Picture:** on launch day the regional depot orders the new kit from the central warehouse once and makes every store wait for that one truck, instead of sending a truck per store.

- **No coalescing:** 2,000 requests over 10 s for one 150 MB layer, with a fill time of 1.25 s, sent 254 fetches to the origin, 38.1 GB, at most 252 at once. Every request that reached a cache node before that node's first fill finished started its own.
- **Single-flight per cache node** (later requests wait for the fetch already running): 4 fetches, one per cache node, because requests were spread over 4 nodes at random.
- **Routing by digest** (consistent hashing of the digest to a cache node, Day 49): 1 fetch.
- **Peer-to-peer:** as I know them, Dragonfly and Uber's Kraken split blobs into pieces and let nodes fetch pieces from each other, and Spegel lets nodes in a Kubernetes cluster serve layers from their local containerd store. The origin then sends about one copy and every node uploads about as much as it downloads.
- **Lazy pulling:** as I know them, eStargz and AWS's SOCI let a container start before its image is fully downloaded by fetching files on demand; that helps large images whose processes read few files.
- **Pre-pulling:** pulling the new image onto nodes before the rollout starts turns the storm into a background trickle.

## 11. Deep dive: the cost of hashing and compression, timed
> **In one line:** hashing is cheap, compressing is the slowest step, and decompressing on the node is part of every cold start.
>
> **Picture:** checking part numbers is quick, packing the box is slow, and unpacking it is the store's job on launch day.

```java
import java.security.*; import java.util.*; import java.util.zip.*;
public class RegistryBench {                                                    // what a registry and a node spend CPU on: digests, gzip, gunzip
    public static void main(String[] a) throws Exception {
        Random r = new Random(1); byte[] data = new byte[64 << 20];             // 64 MiB of text-like bytes: words from a small vocabulary, so gzip has work to do
        String[] words = new String[4096];
        for (int i = 0; i < words.length; i++) { StringBuilder w = new StringBuilder(); for (int k = 3 + r.nextInt(8); k > 0; k--) w.append((char) ('a' + r.nextInt(26))); words[i] = w + " "; }
        for (int p = 0; p < data.length; ) { byte[] w = words[r.nextInt(words.length)].getBytes(); for (int k = 0; k < w.length && p < data.length; k++) data[p++] = w[k]; }
        MessageDigest sha = MessageDigest.getInstance("SHA-256"); byte[] out = new byte[data.length + 1024]; byte[] back = new byte[data.length];
        double shaBest = 1e18, defBest = 1e18, infBest = 1e18; int clen = 0;
        for (int rep = 0; rep < 5; rep++) {                                     // best of 5 after warm-up runs inside the loop
            long t0 = System.nanoTime(); byte[] d = sha.digest(data); long t1 = System.nanoTime();
            Deflater df = new Deflater(Deflater.DEFAULT_COMPRESSION); df.setInput(data); df.finish(); clen = 0; while (!df.finished()) clen += df.deflate(out, clen, out.length - clen); df.end(); long t2 = System.nanoTime();
            Inflater in = new Inflater(); in.setInput(out, 0, clen); int n = 0; while (!in.finished()) n += in.inflate(back, n, back.length - n); in.end(); long t3 = System.nanoTime();
            if (n != data.length || !Arrays.equals(back, data) || d.length != 32) throw new AssertionError();
            if (rep > 0) { shaBest = Math.min(shaBest, t1 - t0); defBest = Math.min(defBest, t2 - t1); infBest = Math.min(infBest, t3 - t2); }
        }
        double mb = data.length / 1e6;
        System.out.printf("SHA-256: %.0f MB/s%n", mb / (shaBest / 1e9));
        System.out.printf("deflate (gzip level 6): %.0f MB/s, compressed to %.1f%% of the input%n", mb / (defBest / 1e9), 100.0 * clen / data.length);
        System.out.printf("inflate (gunzip): %.0f MB/s%n", mb / (infBest / 1e9));
    }
}
```

Real output (JDK 21):

```text
SHA-256: 1746 MB/s
deflate (gzip level 6): 54 MB/s, compressed to 44.2% of the input
inflate (gunzip): 263 MB/s
```

- **Over 7 runs:** SHA-256 ran at 1,664–1,751 MB/s, deflate at 53–55 MB/s and inflate at 257–264 MB/s on one core, and the data compressed to 44.2% of its size.
- **For a 150 MB layer:** 86–90 ms to verify its digest, 2.7–2.8 s to compress on the build machine, 0.57–0.58 s to decompress on each node.
- **What follows:** the registry can hash uploads at line rate on a few cores. Gzip compression is a large part of CI push time, and gunzip is single-threaded per layer in common runtimes, as I know it, so several smaller layers pull faster than one big one. zstd layers (supported in OCI images, as I know it) decompress several times faster than gzip by common benchmarks; I didn't measure that here.

## 12. Tags, signing, replication and scaling
> **In one line:** deploy by digest, sign what you deploy, replicate manifests with their blobs, and scale reads with caches.
>
> **Picture:** order by the exact part number, check the seal, and keep regional copies of the catalogue.

- **Tags move:** a rollout by tag left 91 nodes on the old image and 109 on the new one, because CI moved the tag at minute 4. Deploying by digest (`image@sha256:...`) gave all 200 the tested image. Immutable tags per repository prevent overwriting release tags.
- **Signing:** as I know them, cosign (Sigstore) and Notation store signatures as artifacts attached to the image digest (the referrers API); admission controllers verify them before a pod runs.
- **Replication:** copy a manifest only after all its blobs; a region that receives the manifest first serves an image it can't pull.
- **Scaling reads:** CDN or object-storage redirects for blobs; caches for manifests by digest (immutable) with short TTLs for tags.
- **Scaling writes:** API nodes are stateless; the database holds small rows; blob uploads go straight to object storage with multipart uploads.
- **Rate limits:** as I know it, Docker Hub limits anonymous and free pulls, which is a common reason to run a pull-through cache.

## 13. Failures and changes
> **In one line:** a registry outage stops deploys and autoscaling, so caches must keep serving what they have.
>
> **Picture:** the warehouse's emergency plan.

- **The registry API is down:** nodes with the image keep running; new nodes can't start. Pull-through caches serve blobs and manifests by digest they already hold; deploys by digest keep working from cache.
- **Object storage is slow:** blob redirects time out; caches absorb the hot layers of the current rollout.
- **An upload drops halfway:** resumable chunks continue from the last offset; one request that restarts from 0 sent 2.56 times the layer's size here.
- **GC deleted a blob that was still needed:** soft deletes or object versioning allow a restore; the fix is the `last_seen` rule and a long grace period.
- **A region is lost:** another region has the replicated manifests and blobs; DNS or the client mirror list fails over.
- **A bad image is pushed to a tag:** move the tag back from the tag history, or deploy the previous digest.

## 14. Java built-ins used today, explained
> **In one line:** a hash, a compressor and a few collections.
>
> **Picture:** the warehouse's label printer, packing machine and ledgers.

- **`MessageDigest.getInstance("SHA-256")`:** the digest; `digest(bytes)` returns 32 bytes. Not thread-safe: one instance per thread.
- **`Deflater` / `Inflater`:** zlib's deflate, the compression inside gzip (`GZIPOutputStream` adds the gzip header and checksum); always call `end()` to free native memory.
- **`PriorityQueue<double[]>` with a comparator:** the GC simulation's event queue, ordered by time and then by event kind.
- **`HashMap.putIfAbsent`:** store a blob only if its digest is new; it returns `null` exactly when the blob was added.
- **`Random` with fixed seeds:** reproducible simulations; `-Math.log(1 - u) * mean` draws an exponential gap.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from the estimates.
>
> **Picture:** the orders that went wrong.

1. **Non-reproducible layers** (a build timestamp in a layer): 5.8x dedup instead of 18.8x, 3.2 times more bytes pushed.
2. **GC without a grace period:** 244 of 4,306 pushes failed.
3. **A grace period on upload time only:** 12 failures even at 2 hours, from old blobs a push checked and then lost.
4. **A cache without request coalescing:** 254 origin fetches for one layer instead of 1.
5. **Deploying by tag:** 91 old and 109 new nodes in one rollout.
6. **Uploading large layers in one request on a flaky link:** 2.56 times the bytes.
7. **One huge layer:** slow to compress (2.7–2.8 s for 150 MB here) and decompressed on one core.
8. **Replicating a manifest before its blobs.**
9. **A digest without a repository check:** serving any blob to anyone who knows its digest leaks private layers.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the warehouse manager's form.

- [ ] Blobs stored once by digest; digests verified on upload and on pull.
- [ ] Manifest PUT rejects missing blobs; blobs are linked per repository.
- [ ] Resumable chunked uploads; cross-repository mounts.
- [ ] GC: mark from live manifests, grace on last use (upload, mount, HEAD), soft delete or versioning.
- [ ] Retention policies for CI tags; immutable release tags.
- [ ] Pull-through caches per zone, routed by digest, with single-flight.
- [ ] P2P or pre-pulling for large rollouts.
- [ ] Deploys by digest; signatures verified at admission.
- [ ] Replication copies blobs before manifests.
- [ ] Reproducible builds and sensible layer order in CI.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the warehouse's FAQ.

1. **What is an image, to a registry?** A manifest listing a config and layers by SHA-256 digest; the blobs are stored once each.
2. **How does dedup work?** Identical bytes have the same digest; the client asks HEAD before uploading, and the store keys blobs by digest across all repositories.
3. **Why might dedup not work?** Builds that aren't reproducible: one changed timestamp gives a new digest (5.8x instead of 18.8x here).
4. **Push order?** Blobs first, manifest last; the manifest PUT is the commit and is rejected if a blob is missing.
5. **How do you GC safely?** Mark from live manifests, sweep unreferenced blobs older than a grace period, and refresh a blob's age on every HEAD or mount.
6. **Why digests rather than tags in deploys?** A tag can move mid-rollout (91 old, 109 new here); a digest names exact bytes.
7. **How do you survive 5,000 nodes pulling at once?** Zone caches with single-flight and digest routing (254 fetches down to 1), P2P distribution, pre-pulling.
8. **Where do the bytes flow?** From object storage or a CDN through redirects, not through the API nodes.
9. **How do you handle a flaky upload?** Chunked resumable uploads with a session and an offset.
10. **How do you keep private layers private when blobs are shared?** Link blobs to repositories and authorize by repository, not by digest.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the warehouse's incident log.

1. **"manifest blob unknown" errors appear in CI after GC was enabled.** The sweep deletes blobs between a push's HEAD check and its manifest; refresh `last_seen` on HEAD and lengthen the grace period.
2. **Deploys slow to a crawl when a large service rolls out.** The origin is serving every node; check cache hit rates, single-flight and digest routing, and consider P2P.
3. **Registry storage grows by a full image per build.** Layers aren't reproducible or the layer order busts the cache; compare digests of consecutive builds.
4. **Half the fleet runs a version nobody deployed.** The deploy used a mutable tag that CI moved; deploy by digest and make release tags immutable.
5. **Pushes from one office fail at large layers.** Uploads in one request over a flaky link; use chunked uploads.
6. **Cold starts take long although the network is fast.** Gzip decompression of one large layer; split layers, consider zstd or lazy pulling.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the warehouse's training day and pocket card.

- **Practice:** [Day 75 practice problems](day-75-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (dedup accounting by digest, mark-and-sweep with a grace period on last use, single-flight cache fills, resolving tags that move, resumable chunked uploads, and a retention policy).
- **Quick revision:**
  - Manifest + layers by SHA-256; blobs once across repositories; links per repository.
  - Push blobs first, manifest last; reject missing references.
  - GC: mark, sweep after a grace on last use.
  - Caches with single-flight and digest routing; P2P; pre-pull.
  - Deploy by digest; sign; replicate blobs before manifests.
