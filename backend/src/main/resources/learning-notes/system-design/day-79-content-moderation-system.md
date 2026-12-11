# System Design Day 79: A Content Moderation System (the system that decides, for every post, image and video, whether it may stay up: exact and near-duplicate matching against known-bad hashes, classifiers with two thresholds instead of one, a human review queue ordered by expected harm, appeals, and an audit of every decision; 602 million items a day and 5,850 reviewers; a "93% accurate" single threshold that is wrong 88% of the time it removes something; a review queue ordered by score × views that let 7.5 times fewer harmful views through than first in, first out)

**Goal:**
- Design the moderation pipeline of a large social platform: **matching** uploads against lists of known-bad content, **classifying** the rest, **routing** the uncertain middle to people, **ordering** their queue, handling **user reports and appeals**, and **recording** every decision.
- Know the trade-offs: one threshold vs two, precision vs recall at a low base rate, exact vs perceptual hashes, a full scan vs an index for near matches, first in, first out vs priority by expected harm, and starvation of low-priority items.
- Ready for: "Design a content moderation system", "How do you detect re-uploads of banned images?", "How do you choose a classifier's threshold?", "How many human reviewers do you need?", "Which reports should a reviewer see first?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real classifier, image, hash list or reviewer was involved: volumes, throughputs and score distributions are assumptions fed to arithmetic or to seeded simulations. What I say about real products, PhotoDNA, PDQ and industry practice is as I know it.
- `ModEstimates` and `ModSim` print the same output every run: the same md5 on 6 runs (`a947ee86` and `55aade29`), and the pasted outputs are a 7th.
- `ModBench` times the matching on this box; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`ModSim`):**
  - **Thresholds:** 1,000,000 items, each violating with probability 1%; benign scores drawn from N(0, 1) and violating ones from N(3, 1), an assumed classifier that separates the two classes fairly well. The same items again with N(4, 1) and N(5, 1) for the violating ones.
  - **Hash matching:** 1,000,000 random 64-bit values stand in for perceptual hashes of known-bad images; an "edited copy" flips k distinct random bits of one of them (1,000 copies for each k from 0 to 12), plus 13,000 unrelated random values. A match is a Hamming distance of at most 7. Real perceptual hashes have bits that aren't independent and edits that don't flip bits uniformly, so this shows the indexing, not how robust a real hash is.
  - **Review queue:** one day in minutes; items reach review at a rate rising from 60 a minute at midnight to 140 at noon (Poisson arrivals); each has a calibrated violation probability between 0.2 and 0.9 and a view rate drawn from a Pareto distribution (α = 1.2, at least 1 view a minute, capped at 10,000); reviewers decide 110 items a minute and are always right. Harm is the views a violating item gets before it is decided.
- **What I changed after a run:** the first queue run had reviewers deciding 105 items a minute, which left 3,988 items undecided at midnight under every order and mixed two effects; at 110 a minute the day drains, which isolates the effect of the order. That run also showed priority orders leaving some items waiting over 1,000 minutes, so I added a fourth order with an age cap. I also added the N(4, 1) and N(5, 1) classifiers, because the estimate's 0.2% review band needs a better classifier than N(3, 1). A leftover unused variable was removed from `ModSim`; no number changed.
- **What the runs showed:**
  - **Sizing:** 602,000,000 items a day are 20,902 a second at a 3× peak; the machines are modest (18 GPUs for images, 21 for sampled video frames, 9 CPU cores for text, at the assumed throughputs), while 1,504,000 items a day for human review need 4,178 reviewer shifts a day and 5,850 people.
  - **One threshold at a 1% base rate:** cutting at 1.5 was "93.4% accurate" and caught 93.3% of violations, but only 12.4% of what it removed was violating. Cutting at 4.0 made removals 98.7% right but caught only 16.1%.
  - **Two thresholds:** auto-removing above 4.07 (99.0% right) and sending 0.97 to 4.07 to people caught 98% of violations while reviewers saw 17.26% of items; with the better N(5, 1) classifier, the review band shrank to 0.22% of items.
  - **Hash matching:** every edited copy with up to 7 flipped bits matched its original (8,000 of 8,000), none with 8 or more, and none of 13,000 unrelated hashes; the multi-index checked 1,038 candidates a query instead of 1,000,000, and agreed with a full scan on 2,000 of 2,000 queries.
  - **Review order:** first in, first out let 18,325,785 harmful views through; highest score first 7,157,404; highest score × views first 2,438,769, but some items then waited 998 minutes; with a 4-hour age cap, 3,341,082 and at most 241 minutes.
  - **Timed:** a full scan of 1,000,000 hashes took 234–258 µs a query, the multi-index 6.06–6.87 µs, and an exact `HashSet` lookup 7.2–8.1 ns.
- It builds on Day 57 (real-time fraud detection: scores, rules and review), Day 56 (experimentation, for testing thresholds), Day 6 (message queues), Day 13 (news feed) and low-level design [Day 79](../low-level-design/day-79-minhash-lsh-near-duplicate-detection.md) (MinHash and LSH for near-duplicate text).

---

## 1. The problem
> **In one line:** decide fast and at huge volume what may stay up, with machines doing the bulk and people doing the hard cases, and never let the queue for people become the bottleneck that keeps harm online.
>
> **Picture:** a city's postal sorting office that also inspects every parcel: an X-ray for every box, a list of known dangerous shapes, a team of inspectors for the doubtful ones, and an appeals desk.

- **What arrives:** posts, comments, images, videos, live streams, profiles, ads; uploads plus user reports about things already up.
- **What can be done:** allow, remove, restrict (age gate, reduced distribution, a warning screen), escalate to a specialist team or to law enforcement where the law requires it, and suspend accounts.
- **What makes it hard:** the volume, a low base rate of violations, adversaries who edit content to dodge filters, policies that differ by country and change over time, and the cost of both kinds of mistake: harm left up, and legitimate speech taken down.

## 2. Key definitions
> **In one line:** base rate, precision, recall, threshold, review band, exact hash, perceptual hash, Hamming distance, multi-index hashing, expected harm, appeal.
>
> **Picture:** the labels on the sorting office's machines.

- **Base rate (prevalence):** the share of items that really violate; 1% in the simulation, often far lower for the worst categories, as I know it.
- **Precision:** of the items removed, the share that really violate. **Recall:** of the violating items, the share removed.
- **Accuracy:** the share of all decisions that are right; at a low base rate it is dominated by the easy benign items and says little.
- **Threshold:** the score above which an action is taken; **two thresholds** split items into auto-remove, human review and allow.
- **Review band:** the scores between the two thresholds; its size sets the human workload.
- **Exact hash (for example SHA-256):** identical files only; one changed byte gives a new hash.
- **Perceptual hash:** a short fingerprint of what an image looks like, so resized, recompressed or slightly edited copies have nearby fingerprints; PhotoDNA and Meta's open-source PDQ (256 bits) are examples, as I know them.
- **Hamming distance:** the number of differing bits between two fingerprints; `Long.bitCount(a ^ b)`.
- **Multi-index hashing:** splitting a fingerprint into chunks and indexing each chunk, so that by the pigeonhole principle a near match must agree closely in at least one chunk.
- **Expected harm:** probability of violating × the views it would get before a decision; the order the review queue should approximate.
- **Appeal:** a user's request to review a decision again, by a different reviewer.

## 3. Step 1: requirements
> **In one line:** check everything on upload, act within seconds for the clear cases and within hours for the rest, and explain every decision.
>
> **Picture:** the sorting office's service charter.

- **Functional:**
  - Check every new item against known-bad lists (exact and perceptual hashes) and classifiers, before or right after it goes live.
  - Act: allow, remove, restrict, escalate; notify the author with the policy and a way to appeal.
  - Take user reports, merge duplicates about the same item, and feed them into review.
  - A review tool: queues by policy area and language, context (the item, the account's history, the report reasons), decisions with policy labels.
  - Appeals, re-review, and the restoring of wrongly removed items.
  - Re-scan old content when a new hash is added or a policy changes.
- **Non-functional:**
  - **Latency:** hash checks in milliseconds on upload; classifiers within seconds; the worst categories decided within minutes, the rest within hours.
  - **Scale:** 602 million items a day, 20,902 a second at peak.
  - **Quality:** precision of automatic removals measured and kept high (99% in the simulation's choice), recall tracked by sampling.
  - **Accountability:** every decision logged with the model version, the thresholds, the reviewer and the policy, for audits, appeals and transparency reports.
  - **Reviewer wellbeing:** limits on exposure to the worst material, blurring by default, as I know common practice.

## 4. Step 2: estimates
> **In one line:** the machines are cheap; the people are the cost, and the size of the review band decides how many you need.
>
> **Picture:** the sorting office's staffing sheet.

```java
public class ModEstimates {                                                     // back-of-the-envelope sizing for a content moderation system; every input is an assumption
    public static void main(String[] a) {
        long posts = 500_000_000L, images = 100_000_000L, videos = 2_000_000L, videoSec = 60, peak = 3;
        long items = posts + images + videos;
        System.out.printf("items a day: %,d text posts + %,d images + %,d videos = %,d (%,d a second on average, %,d at a peak of %dx)%n",
            posts, images, videos, items, items / 86_400, items * peak / 86_400, peak);
        long imgPeak = images * peak / 86_400, gpuImg = 200, frames = videos * videoSec, framePeak = frames * peak / 86_400;
        System.out.printf("image classifier: %,d images a second at peak / %d per GPU = %d GPUs; video sampled at 1 frame a second: %,d frames a day, %,d a second at peak = %d GPUs%n",
            imgPeak, gpuImg, (imgPeak + gpuImg - 1) / gpuImg, frames, framePeak, (framePeak + gpuImg - 1) / gpuImg);
        long textPeak = posts * peak / 86_400, perCore = 2_000;
        System.out.printf("text classifier: %,d posts a second at peak / %,d per CPU core = %d cores%n", textPeak, perCore, (textPeak + perCore - 1) / perCore);
        double band = 0.002; long reports = 300_000, review = Math.round(items * band) + reports, perShift = 60 * 6;
        long reviewerDays = (review + perShift - 1) / perShift;
        System.out.printf("human review: %.1f%% of items in the uncertain band = %,d + %,d user reports (after merging duplicates) = %,d a day%n", band * 100, Math.round(items * band), reports, review);
        System.out.printf("  at 60 items an hour for 6 productive hours = %d a shift: %,d reviewer shifts a day; 7-day cover with 5 shifts a person a week: %,d people%n",
            perShift, reviewerDays, (reviewerDays * 7 + 4) / 5);
        long hashes = 10_000_000L, bytesPer = 8 + 8;
        System.out.printf("known-bad hash list: %,d hashes x %d bytes (64-bit hash + id) = %,d MB, small enough to keep in memory on every matcher%n", hashes, bytesPer, hashes * bytesPer / 1_000_000);
        long decision = 200;
        System.out.printf("decision log: %,d items x %d bytes = %,d GB a day, %,.1f TB a year%n", items, decision, items * decision / 1_000_000_000L, items * decision * 365 / 1e12);
        double appealRate = 0.02; long removedByHumans = Math.round(review * 0.4);
        System.out.printf("appeals: if 40%% of reviewed items are removed (%,d) and 2%% of those are appealed: %,d appeals a day = %,d more reviewer shifts%n",
            removedByHumans, Math.round(removedByHumans * appealRate), (Math.round(removedByHumans * appealRate) + perShift - 1) / perShift);
    }
}
```

Real output (JDK 21):

```text
items a day: 500,000,000 text posts + 100,000,000 images + 2,000,000 videos = 602,000,000 (6,967 a second on average, 20,902 at a peak of 3x)
image classifier: 3,472 images a second at peak / 200 per GPU = 18 GPUs; video sampled at 1 frame a second: 120,000,000 frames a day, 4,166 a second at peak = 21 GPUs
text classifier: 17,361 posts a second at peak / 2,000 per CPU core = 9 cores
human review: 0.2% of items in the uncertain band = 1,204,000 + 300,000 user reports (after merging duplicates) = 1,504,000 a day
  at 60 items an hour for 6 productive hours = 360 a shift: 4,178 reviewer shifts a day; 7-day cover with 5 shifts a person a week: 5,850 people
known-bad hash list: 10,000,000 hashes x 16 bytes (64-bit hash + id) = 160 MB, small enough to keep in memory on every matcher
decision log: 602,000,000 items x 200 bytes = 120 GB a day, 43.9 TB a year
appeals: if 40% of reviewed items are removed (601,600) and 2% of those are appealed: 12,032 appeals a day = 34 more reviewer shifts
```

- **The human queue dominates:** about 39 GPUs and 9 CPU cores of classifiers at the assumed throughputs, against 5,850 reviewers. Halving the review band saves thousands of people; a faster model saves a few machines.
- **The band is the knob:** 0.2% of 602 million is 1,204,000 items a day; section 8 shows that a band that small needs a classifier much better than a "pretty good" one.
- **The hash list is small:** 10 million hashes in 160 MB fit in memory on every matching server, so matching scales by adding replicas.
- **The decision log** is about 120 GB a day; keep it, because appeals, audits and retraining all read it.

## 5. Step 3: the API
> **In one line:** a synchronous check on upload, asynchronous verdicts, reports in, decisions out.
>
> **Picture:** the sorting office's forms.

```text
POST /v1/moderation/check      {item_id, type, content_ref, author_id, surface}  -> {verdict: allow|hold|remove, reasons, check_id}   (hash match + fast models, < 100 ms)
POST /v1/reports               {item_id, reporter_id, reason}                    -> {report_id, merged_into_case}
GET  /v1/review/next?queue=hate-es                                                -> {case_id, item, context, reports, scores, deadline}
POST /v1/review/{case_id}/decision {action, policy_label, notes}                  -> {decision_id}
POST /v1/appeals               {decision_id, user_statement}                      -> {appeal_id}
POST /v1/hashes                {hash, type: pdq|sha256, label, source}            -> {hash_id}   (then a re-scan of existing content)
Events: item.created -> classifiers -> moderation.verdict; decision.made -> enforcement, notification, audit
```

- **Fail closed or open?** If the check service is down, the upload path must choose: hold uploads (safe, angry users) or publish and check later (fast, risky); many choose by surface and risk, for example holding uploads from new accounts, as I know it.
- **Idempotent decisions:** a decision carries the case and version, so a double click or a retry doesn't remove twice or overwrite a newer decision.

## 6. Step 4: the data model
> **In one line:** items and their scores, cases that group reports, decisions with full provenance, and hash lists by source.
>
> **Picture:** the parcel log, the inspection files and the list of known dangerous shapes.

- **`item_score(item_id, model, model_version, policy, score, computed_at)`:** one row per model and policy; kept so a threshold change can be replayed.
- **`case(case_id, item_id, queue, priority, opened_at, deadline, state open|assigned|decided, report_count)`:** reports about one item merge into one case.
- **`report(report_id, item_id, reporter_id, reason, created_at, case_id)`.**
- **`decision(decision_id, case_id, action, policy_label, decided_by (reviewer or model+version+threshold), decided_at, supersedes)`:** an appeal creates a new decision that supersedes the old one; nothing is overwritten.
- **`hash_entry(hash_id, type, value, label, source, added_at)`:** sources are internal decisions and industry hash-sharing programmes, as I know them; a matcher loads them into an in-memory index (section 9).
- **`reviewer(reviewer_id, languages, queues, exposure_minutes_today)`.**
- **Storage:** scores and decisions in a partitioned store keyed by item; queues in a priority store (section 10); the decision log also streamed to the warehouse for metrics and training.

## 7. Step 5: the high-level design
> **In one line:** a fast synchronous path for hashes and cheap models, an asynchronous path for heavy models, a router with two thresholds, and a prioritised human queue.
>
> **Picture:** the conveyor: the X-ray at the door, the specialists' lab behind it, and the inspectors' room at the end.

```text
upload --> [check service: exact hash, perceptual-hash index, fast text/image models] --> verdict (allow | hold | remove) --> publish or block
                 |
            item.created event
                 v
          [heavy models: video frames, OCR, audio, account signals] --> scores --> [router: two thresholds per policy and surface]
                                                                                     |             |               |
                                                                                auto-remove   review queue       allow
user reports --> [merge into cases] ---------------------------------------------------^              |
                                                                                          [review tool, queues by policy and language,
                                                                                           ordered by expected harm, with an age cap]
                                                                                                         |
                                                                            decisions --> enforcement, notifications, appeals, audit log, training data
new hash or policy change --> [re-scan job over existing content]
```

- **Two paths:** the check on upload must be quick, so it runs only hashes and cheap models; heavy models run asynchronously and can take an item down after it went up.
- **The router owns the thresholds,** per policy, surface and country, versioned, and changed through experiments (Day 56) rather than by hand.
- **The review queue** is a priority queue per policy area and language, ordered by expected harm (section 10).
- **Feedback:** reviewer decisions become labelled training data, and removals of a new image add its hash to the list.

## 8. Deep dive: thresholds at a low base rate
> **In one line:** at a 1% base rate a classifier that is "93% accurate" can be wrong most of the times it acts; use one threshold for confident removal, another below which you allow, and send the middle to people.
>
> **Picture:** a metal detector at an airport where 1 traveller in 100 carries metal: set it sensitive and it beeps at hundreds of innocent travellers for every real case, so the beeps go to a guard, and only an unmistakable shape is confiscated automatically.

```java
import java.util.*;

public class ModSim {                                                           // seeded simulations: thresholds at a low base rate, near-duplicate hash matching, and review-queue order
    // ---------- A. thresholds: 1,000,000 items, 1% violating; scores benign ~ N(0,1), violating ~ N(3,1) (an assumed, fairly good classifier)
    static void thresholds(int sep) {
        Random r = new Random(791); int n = 1_000_000; double[] s = new double[n]; boolean[] bad = new boolean[n]; int nBad = 0;
        for (int i = 0; i < n; i++) { bad[i] = r.nextDouble() < 0.01; if (bad[i]) nBad++; s[i] = r.nextGaussian() + (bad[i] ? sep : 0); }
        if (sep == 3) {
        System.out.printf("A. %,d items, %,d violating (%.2f%%); benign scores ~ N(0,1), violating ~ N(3,1)%n", n, nBad, 100.0 * nBad / n);
        System.out.println("   one threshold t: remove everything above it");
        System.out.println("     t     removed   of them violating   precision   recall   accuracy");
        for (double t : new double[] {1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0}) {
            int rem = 0, tp = 0;
            for (int i = 0; i < n; i++) if (s[i] > t) { rem++; if (bad[i]) tp++; }
            int fn = nBad - tp, fp = rem - tp; double acc = (n - fn - fp) / (double) n;
            System.out.printf("   %4.1f  %,9d  %,10d          %5.1f%%    %5.1f%%    %5.1f%%%n", t, rem, tp, 100.0 * tp / rem, 100.0 * tp / nBad, 100 * acc);
        }
        }
        Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (x, y) -> Double.compare(s[y], s[x]));                // highest score first
        int tp = 0, hiCount = 0; double tHigh = Double.NaN;                     // t_high: the lowest cut whose removals are still >= 99% violating
        for (int k = 0; k < n; k++) { if (bad[idx[k]]) tp++; if (tp >= 0.99 * (k + 1) && k + 1 >= 100) { hiCount = k + 1; tHigh = s[idx[k]]; } }
        int hiTp = 0; for (int k = 0; k < hiCount; k++) if (bad[idx[k]]) hiTp++;
        int seen = 0, loCount = 0; double tLow = Double.NaN;                    // t_low: the highest cut above which 98% of the violations lie
        for (int k = 0; k < n; k++) { if (bad[idx[k]]) seen++; if (seen >= 0.98 * nBad) { loCount = k + 1; tLow = s[idx[k]]; break; } }
        int bandBad = seen - hiTp, band = loCount - hiCount;
        if (sep != 3) { System.out.printf("   the same with violating ~ N(%d,1): auto-remove %,d (%.1f%% violating), review %,d = %.2f%% of all items (%.1f%% of them violating), missed %d%n",
            sep, hiCount, 100.0 * hiTp / hiCount, band, 100.0 * band / n, 100.0 * bandBad / band, nBad - seen); return; }
        System.out.printf("   two thresholds: auto-remove above %.2f (%,d items, %,d violating = %.1f%%), human review between %.2f and %.2f (%,d items, %,d violating), allow below (%,d violations missed = %.1f%%)%n",
            tHigh, hiCount, hiTp, 100.0 * hiTp / hiCount, tLow, tHigh, band, bandBad, nBad - seen, 100.0 * (nBad - seen) / nBad);
        System.out.printf("   reviewers see %.2f%% of all items instead of 100%%, and %.1f%% of what they see is violating%n", 100.0 * band / n, 100.0 * bandBad / band);
    }
    // ---------- B. near-duplicate matching: 64-bit stand-ins for perceptual hashes, an edit = k flipped bits, match if Hamming distance <= 7
    static final int D = 7;
    static int[] start = new int[4 * 65_537], ids; static long[] db;
    static void build(long[] h) {                                               // 4 tables (16 bits each) as compressed bucket arrays
        db = h; ids = new int[4 * h.length]; int[] cnt = new int[4 * 65_537];
        for (long x : h) for (int c = 0; c < 4; c++) cnt[c * 65_537 + (int) (x >>> (16 * c) & 0xFFFF) + 1]++;
        for (int i = 1; i < cnt.length; i++) cnt[i] += cnt[i - 1];
        System.arraycopy(cnt, 0, start, 0, cnt.length); int[] pos = cnt.clone();
        for (int i = 0; i < h.length; i++) for (int c = 0; c < 4; c++) ids[pos[c * 65_537 + (int) (h[i] >>> (16 * c) & 0xFFFF)]++] = i;
    }
    static long cands;
    static int[] query(long q) {                                                // pigeonhole: distance <= 7 over 4 chunks means some chunk differs in <= 1 bit
        int best = -1, bd = 65;
        for (int c = 0; c < 4; c++) {
            int key = (int) (q >>> (16 * c) & 0xFFFF);
            for (int b = -1; b < 16; b++) {
                int k = b < 0 ? key : key ^ (1 << b), base = c * 65_537 + k;
                for (int j = start[base]; j < start[base + 1]; j++) {
                    int id = ids[j]; cands++; int d = Long.bitCount(db[id] ^ q);
                    if (d < bd || d == bd && id < best) { bd = d; best = id; }
                }
            }
        }
        return bd <= D ? new int[] {best, bd} : null;
    }
    static int[] brute(long q) {
        int best = -1, bd = 65;
        for (int i = 0; i < db.length; i++) { int d = Long.bitCount(db[i] ^ q); if (d < bd) { bd = d; best = i; } }
        return bd <= D ? new int[] {best, bd} : null;
    }
    static long flip(long x, int k, Random r) { long m = 0; while (Long.bitCount(m) < k) m |= 1L << r.nextInt(64); return x ^ m; }
    static void hashes() {
        Random r = new Random(792); int n = 1_000_000; long[] h = new long[n]; for (int i = 0; i < n; i++) h[i] = r.nextLong(); build(h);
        int q = 13_000; int[] found = new int[13], tot = new int[13]; int wrong = 0, unrelatedHits = 0, agree = 0, compared = 0;
        long[] qs = new long[2 * q]; int[] orig = new int[q], ks = new int[q];
        for (int i = 0; i < q; i++) { orig[i] = r.nextInt(n); ks[i] = i % 13; qs[i] = flip(h[orig[i]], ks[i], r); }
        for (int i = 0; i < q; i++) qs[q + i] = r.nextLong();
        cands = 0;
        for (int i = 0; i < 2 * q; i++) {
            int[] m = query(qs[i]);
            if (i < q) { tot[ks[i]]++; if (m != null) { found[ks[i]]++; if (m[0] != orig[i]) wrong++; } }
            else if (m != null) unrelatedHits++;
            if (i % 13 == 0) { int[] b = brute(qs[i]); compared++; if (Arrays.equals(m, b)) agree++; }
        }
        System.out.printf("B. %,d known-bad hashes (random 64-bit values standing in for perceptual hashes); match = Hamming distance <= %d%n", n, D);
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k <= 12; k++) sb.append(String.format(" %d:%d/%d", k, found[k], tot[k]));
        System.out.println("   edited copies matched, by bits flipped:" + sb);
        System.out.printf("   matched to a different hash than the original: %d; unrelated random hashes matched: %d of %,d%n", wrong, unrelatedHits, q);
        System.out.printf("   multi-index (4 tables of 16 bits, each probed at its key and its 16 one-bit neighbours): %,d candidates checked per query on average, against %,d for a full scan%n", cands / (2 * q), n);
        System.out.printf("   multi-index and full scan gave the same answer on %,d of %,d queries compared%n", agree, compared);
        System.out.printf("   chance that a random hash lies within %d bits of a given one: %,d / 2^64 = %.2e, so %,d entries give about %.1e false matches a query%n", D, sumBinom(D), sumBinom(D) / Math.pow(2, 64), n, n * sumBinom(D) / Math.pow(2, 64));
    }
    static long binom(int n, int k) { long c = 1; for (int i = 0; i < k; i++) c = c * (n - i) / (i + 1); return c; }
    static long sumBinom(int d) { long s = 0; for (int k = 0; k <= d; k++) s += binom(64, k); return s; }
    // ---------- C. review queue for one day: arrivals 60-140 a minute (100 on average), 110 reviews a minute; harm = views of violating items before a decision
    record Item(int arrive, double p, boolean bad, double views) {}
    static void queue() {
        Random r = new Random(793); List<Item> all = new ArrayList<>();
        for (int t = 0; t < 1440; t++) {
            double rate = 100 + 40 * Math.sin(2 * Math.PI * t / 1440 - Math.PI / 2); int k = poisson(rate, r);
            for (int i = 0; i < k; i++) {
                double p = 0.2 + 0.7 * r.nextDouble(); boolean bad = r.nextDouble() < p;    // the classifier's probability is calibrated here (assumed)
                double v = Math.min(10_000, 1 / Math.pow(1 - r.nextDouble(), 1 / 1.2)); // views a minute: Pareto, alpha 1.2, at least 1, capped at 10,000
                all.add(new Item(t, p, bad, v));
            }
        }
        double totalV = 0; int nb = 0; for (Item it : all) { if (it.bad()) { nb++; totalV += it.views(); } }
        System.out.printf("C. one day: %,d items reach review (%,d violating); 110 decisions a minute; views a minute per item Pareto(1.2), mean of violating %.1f%n", all.size(), nb, totalV / nb);
        System.out.println("   order                       harmful views before decision   violating decided within 1 h   median wait   longest wait   left at midnight");
        String[] names = {"first in, first out", "highest score first", "highest score x views first", "score x views, 4 h age cap"};
        List<Comparator<Item>> ord = List.of(Comparator.comparingInt(Item::arrive), Comparator.comparingDouble((Item x) -> -x.p()).thenComparingInt(Item::arrive),
            Comparator.comparingDouble((Item x) -> -x.p() * x.views()).thenComparingInt(Item::arrive));
        for (int o = 0; o < 4; o++) {
            PriorityQueue<Item> pq = new PriorityQueue<>(ord.get(Math.min(o, 2))); ArrayDeque<Item> fifo = new ArrayDeque<>(); Set<Item> done = Collections.newSetFromMap(new IdentityHashMap<>());
            int next = 0; double harm = 0; int badIn1h = 0; List<Integer> waits = new ArrayList<>();
            for (int t = 0; t < 1440; t++) {
                while (next < all.size() && all.get(next).arrive() == t) { pq.add(all.get(next)); fifo.add(all.get(next++)); }
                for (int c = 0; c < 110 && !pq.isEmpty(); c++) {
                    while (!fifo.isEmpty() && done.contains(fifo.peekFirst())) fifo.pollFirst();
                    Item it;
                    if (o == 3 && !fifo.isEmpty() && t - fifo.peekFirst().arrive() > 240) { it = fifo.pollFirst(); pq.remove(it); }   // anything over 4 h goes first
                    else it = pq.poll();
                    done.add(it); int w = t - it.arrive(); waits.add(w);
                    if (it.bad()) { harm += it.views() * w; if (w <= 60) badIn1h++; }
                }
            }
            int left = pq.size(); for (Item it : pq) if (it.bad()) harm += it.views() * (1440 - it.arrive());
            Collections.sort(waits);
            System.out.printf("   %-27s %,14.0f                  %5.1f%%                     %4d min      %4d min      %,6d%n", names[o], harm, 100.0 * badIn1h / nb, waits.get(waits.size() / 2), waits.get(waits.size() - 1), left);
        }
    }
    static int poisson(double l, Random r) { double L = Math.exp(-l), p = 1; int k = 0; do { k++; p *= r.nextDouble(); } while (p > L); return k - 1; }
    public static void main(String[] a) { thresholds(3); thresholds(4); thresholds(5); hashes(); queue(); }
}
```

Real output (JDK 21):

```text
A. 1,000,000 items, 9,993 violating (1.00%); benign scores ~ N(0,1), violating ~ N(3,1)
   one threshold t: remove everything above it
     t     removed   of them violating   precision   recall   accuracy
    1.0    166,566       9,779            5.9%     97.9%     84.3%
    1.5     75,157       9,325           12.4%     93.3%     93.4%
    2.0     30,687       8,437           27.5%     84.4%     97.6%
    2.5     12,931       6,905           53.4%     69.1%     99.1%
    3.0      6,382       5,070           79.4%     50.7%     99.4%
    3.5      3,375       3,144           93.2%     31.5%     99.3%
    4.0      1,633       1,612           98.7%     16.1%     99.2%
   two thresholds: auto-remove above 4.07 (1,447 items, 1,433 violating = 99.0%), human review between 0.97 and 4.07 (172,633 items, 8,361 violating), allow below (199 violations missed = 2.0%)
   reviewers see 17.26% of all items instead of 100%, and 4.8% of what they see is violating
   the same with violating ~ N(4,1): auto-remove 5,827 (99.0% violating), review 28,010 = 2.80% of all items (14.4% of them violating), missed 199
   the same with violating ~ N(5,1): auto-remove 9,064 (99.0% violating), review 2,200 = 0.22% of all items (37.3% of them violating), missed 199
B. 1,000,000 known-bad hashes (random 64-bit values standing in for perceptual hashes); match = Hamming distance <= 7
   edited copies matched, by bits flipped: 0:1000/1000 1:1000/1000 2:1000/1000 3:1000/1000 4:1000/1000 5:1000/1000 6:1000/1000 7:1000/1000 8:0/1000 9:0/1000 10:0/1000 11:0/1000 12:0/1000
   matched to a different hash than the original: 0; unrelated random hashes matched: 0 of 13,000
   multi-index (4 tables of 16 bits, each probed at its key and its 16 one-bit neighbours): 1,038 candidates checked per query on average, against 1,000,000 for a full scan
   multi-index and full scan gave the same answer on 2,000 of 2,000 queries compared
   chance that a random hash lies within 7 bits of a given one: 704,494,193 / 2^64 = 3.82e-11, so 1,000,000 entries give about 3.8e-05 false matches a query
C. one day: 144,588 items reach review (79,721 violating); 110 decisions a minute; views a minute per item Pareto(1.2), mean of violating 5.2
   order                       harmful views before decision   violating decided within 1 h   median wait   longest wait   left at midnight
   first in, first out             18,325,785                   60.2%                       40 min       108 min           0
   highest score first              7,157,404                   95.0%                        0 min       995 min           0
   highest score x views first      2,438,769                   93.8%                        0 min       998 min           0
   score x views, 4 h age cap       3,341,082                   85.9%                        0 min       241 min           0
```

- **Accuracy misleads:** cutting at 1.5 gave 93.4% accuracy and 93.3% recall, yet only 9,325 of 75,157 removals (12.4%) were violating, so 65,832 legitimate items would be taken down. At 2.5 accuracy rose to 99.1% and precision was still only 53.4%.
- **One threshold forces a bad choice:** at 4.0, removals were 98.7% right, but only 16.1% of violations were caught.
- **Two thresholds:** auto-remove above 4.07 (1,447 items, 99.0% violating), review 0.97 to 4.07 (172,633 items, 8,361 of them violating), allow below (199 violations missed, 2.0%). Reviewers see 17.26% of all items, and 4.8% of what they see violates.
- **The classifier decides the cost:** for the same 99% precision and 98% recall, the review band was 17.26% of items with violating scores N(3, 1), 2.80% with N(4, 1) and 0.22% with N(5, 1). Section 4's 0.2% assumes the better model; every improvement in separation cuts reviewers, not machines.
- **Choose thresholds per policy:** the cost of a miss differs (child safety against spam), so does the threshold; set them from a labelled sample, and re-check them when the base rate moves, because precision depends on it.
- **Calibration:** a score is only a probability if the model is calibrated on the current traffic; after a retrain, re-derive thresholds instead of reusing numbers.

## 9. Deep dive: matching known-bad content
> **In one line:** exact hashes catch identical files, perceptual hashes catch edited copies, and a multi-index finds near fingerprints without scanning the whole list.
>
> **Picture:** a wanted-poster wall: an exact match by fingerprint card is instant; recognising a face with a new beard needs a smarter comparison, and you don't want to walk past every poster for each visitor.

- **Exact hashes break on one changed byte:** a resize or re-encode gives a new SHA-256, so exact hashes catch only lazy re-uploads; they cost one lookup (7.2–8.1 ns in a `HashSet` here).
- **Perceptual hashes tolerate edits:** nearby images get nearby fingerprints; a match is a Hamming distance below a threshold. In the stand-in, every copy with up to 7 flipped bits matched its original (1,000 of 1,000 for each k from 0 to 7), none with 8 or more, and none of 13,000 unrelated hashes.
- **Why unrelated hashes don't match:** 704,494,193 of the 2^64 values lie within 7 bits of a given one, 3.82 × 10⁻¹¹; against 1,000,000 entries that is about 3.8 × 10⁻⁵ false matches a query. Real perceptual hashes aren't uniform, so real thresholds are set from labelled pairs, not from this formula.
- **The multi-index:** split the 64 bits into 4 chunks of 16. If two hashes differ in at most 7 bits, at least one chunk differs in at most 1 (4 chunks with 2 or more differing bits would be 8). So probe each chunk's table at its key and its 16 one-bit neighbours: 1,038 candidates a query on average instead of 1,000,000, and the same answer as a full scan on 2,000 of 2,000 queries.
- **The threshold sets the index:** a larger distance needs more chunks or a wider probe; with 256-bit hashes such as PDQ and thresholds around 30 bits, as I know them, production systems use more chunks, or vantage-point trees, or approximate nearest-neighbour indexes.
- **Text has its own near-duplicate tools:** shingles with MinHash and LSH (low-level design Day 79) find copied text with small edits.
- **Hash lists are shared:** industry programmes share hashes of the worst material, so one platform's removal protects others, as I know it.

## 10. Deep dive: ordering the human review queue
> **In one line:** order by expected harm (probability × reach), not by arrival, and cap the age so nothing waits forever.
>
> **Picture:** an emergency department: the triage nurse sees the most urgent first, but a patient who has waited four hours is seen next whatever their score.

- **First in, first out wastes the reviewers' time on the wrong items:** 18,325,785 views of violating items before a decision, 60.2% of violating items decided within an hour, median wait 40 minutes.
- **Highest score first:** 7,157,404 harmful views and 95.0% decided within an hour; the median wait drops to 0 because most items are seen at once, but low-scoring items wait for the night (longest 995 minutes).
- **Highest score × views first:** 2,438,769 harmful views, 7.5 times fewer than first in, first out: a viral violating post gets seen first, because each of its minutes costs thousands of views. The longest wait was 998 minutes.
- **With a 4-hour age cap:** 3,341,082 harmful views and a longest wait of 241 minutes. The cap costs about 0.9 million views in this run and buys a promise to every reporter and author; user reports and appeals usually need such a deadline, and as I know it, some countries' rules require one.
- **Views change while items wait:** the simulation fixes each item's view rate; a real queue re-scores items as their reach grows, so a post that starts to go viral jumps the queue.
- **Capacity matters as much as order:** in my first run, at 105 decisions a minute, 3,988 items were left at midnight under every order; when arrivals exceed capacity for long, no order saves you, only a smaller band, more reviewers, or automatic interim actions (reduce distribution while waiting).
- **Route by skill:** separate queues by policy area and language, so the priority is computed within what a reviewer can judge.

## 11. Deep dive: reports, appeals and quality
> **In one line:** merge reports into cases, weigh reporters by their track record, re-review appeals with a different person, and measure quality by sampling.
>
> **Picture:** the inspectors' supervisor re-opening a random sample of closed files every week.

- **Reports:** many reports of one item are one case with a count; a burst of reports on one post can be a brigade, so weigh reporters by how often their past reports were upheld.
- **Appeals:** a different reviewer, ideally more senior, sees the item without the first decision's label, so the second look is independent; overturn rates per policy and per model show where thresholds are wrong.
- **Quality sampling:** a random sample of automatic and human decisions is re-reviewed by experts to estimate precision; a random sample of allowed items estimates the violations missed (recall), which no other signal shows.
- **Reviewer agreement:** two reviewers on the same sample show whether a policy is clear enough to apply consistently.
- **Feedback into models:** decisions and overturned decisions are training labels; keep the model version with each so a bad model can be found and its decisions re-checked.

## 12. Deep dive: the cost of matching, timed
> **In one line:** an index turns a quarter-millisecond scan into microseconds; an exact lookup is nanoseconds.
>
> **Picture:** checking a visitor against the wanted wall by walking past every poster, by going straight to the right shelf, or by a fingerprint card in a drawer.

```java
import java.util.*;

public class ModBench {                                                         // timed: a full Hamming scan of 1,000,000 hashes, the multi-index lookup, and an exact HashSet lookup
    static int[] start = new int[4 * 65_537], ids; static long[] db;
    static void build(long[] h) {
        db = h; ids = new int[4 * h.length]; int[] cnt = new int[4 * 65_537];
        for (long x : h) for (int c = 0; c < 4; c++) cnt[c * 65_537 + (int) (x >>> (16 * c) & 0xFFFF) + 1]++;
        for (int i = 1; i < cnt.length; i++) cnt[i] += cnt[i - 1];
        System.arraycopy(cnt, 0, start, 0, cnt.length); int[] pos = cnt.clone();
        for (int i = 0; i < h.length; i++) for (int c = 0; c < 4; c++) ids[pos[c * 65_537 + (int) (h[i] >>> (16 * c) & 0xFFFF)]++] = i;
    }
    static int mih(long q) {
        int bd = 65;
        for (int c = 0; c < 4; c++) {
            int key = (int) (q >>> (16 * c) & 0xFFFF);
            for (int b = -1; b < 16; b++) {
                int base = c * 65_537 + (b < 0 ? key : key ^ (1 << b));
                for (int j = start[base]; j < start[base + 1]; j++) bd = Math.min(bd, Long.bitCount(db[ids[j]] ^ q));
            }
        }
        return bd;
    }
    static int scan(long q) { int bd = 65; for (long x : db) bd = Math.min(bd, Long.bitCount(x ^ q)); return bd; }
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(794); int n = 1_000_000; long[] h = new long[n]; for (int i = 0; i < n; i++) h[i] = r.nextLong();
        long b0 = System.nanoTime(); build(h); long b1 = System.nanoTime();
        HashSet<Long> set = new HashSet<>(); for (long x : h) set.add(x);
        long[] q = new long[2_000]; for (int i = 0; i < q.length; i++) q[i] = i % 2 == 0 ? h[r.nextInt(n)] ^ (1L << r.nextInt(64)) ^ (1L << r.nextInt(64)) : r.nextLong();
        long sink = 0; double[] ts = new double[5], tm = new double[5], th = new double[5];
        for (int rep = -2; rep < 5; rep++) {                                    // 2 untimed warm-up rounds, then 5 timed
            long t0 = System.nanoTime(); for (int i = 0; i < 200; i++) sink += scan(q[i]); long t1 = System.nanoTime();
            for (long x : q) sink += mih(x); long t2 = System.nanoTime();
            for (int k = 0; k < 100; k++) for (long x : q) sink += set.contains(x) ? 1 : 0; long t3 = System.nanoTime();
            if (rep >= 0) { ts[rep] = (t1 - t0) / 200.0 / 1000; tm[rep] = (t2 - t1) / (double) q.length / 1000; th[rep] = (t3 - t2) / (100.0 * q.length); }
        }
        System.out.printf("building the multi-index over %,d hashes: %.0f ms%n", n, (b1 - b0) / 1e6);
        System.out.printf("per query (median of 5): full scan %.0f us, multi-index %.2f us, exact HashSet lookup %.1f ns%n", median(ts), median(tm), median(th));
        System.out.println("(checksum " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
building the multi-index over 1,000,000 hashes: 44 ms
per query (median of 5): full scan 248 us, multi-index 6.87 us, exact HashSet lookup 8.1 ns
(checksum true)
```

- **Over 7 runs, one thread, 1,000,000 hashes in memory:**

  | Operation | Time per query |
  |---|---|
  | full Hamming scan | 234–258 µs |
  | multi-index lookup (distance ≤ 7) | 6.06–6.87 µs |
  | exact `HashSet<Long>` lookup | 7.2–8.1 ns |
  | building the multi-index | 43–49 ms in all |

- **The index checks 963 times fewer candidates but is only 36–41 times faster:** the scan reads one array in order, which the CPU streams quickly, while the index jumps to scattered entries. I didn't measure why; that is my guess.
- **At 20,902 uploads a second** (section 4) a full scan would need about 5 CPU cores for each million hashes just to match, against a fraction of one core with the index.
- **One machine's numbers:** a different CPU gives different numbers; the ratio between the approaches is the point.

## 13. Policies, regions, scaling and failures
> **In one line:** policy as versioned data, per-country rules, matchers replicated everywhere, queues that degrade gracefully, and reviewers protected.
>
> **Picture:** the sorting office's rulebook, its branches in other countries, and its plan for a bad day.

- **Policies as data:** thresholds and actions per policy, surface and country in versioned configuration (Day 37's feature flags), so a change can be tested, rolled out gradually and rolled back.
- **Regions:** some content is legal in one country and not another; restrict by country instead of removing everywhere, and keep the data where the law requires it.
- **Scaling:** matchers and fast models are stateless replicas behind the upload path; heavy models consume events from a queue (Day 6) and scale with the backlog; the review queue is partitioned by policy area and language.
- **Failures:**
  - **The check service is down:** decide per surface whether to hold or publish and check later (section 5), and re-scan everything published during the outage.
  - **A model regression:** removals jump or drop sharply; alert on the removal rate per model and policy, keep the previous model ready, and re-review decisions made by the bad version.
  - **A flood of reports or a viral attack:** automatic interim actions (reduced distribution, a warning screen) while people catch up.
  - **The review queue backs up:** the age cap and the priority keep the worst cases moving; staffing is the only real fix.
- **Reviewers:** blur by default, rotate them off the worst queues, cap daily exposure, and give them support, as I know good practice.

## 14. Java built-ins used today, explained
> **In one line:** bit counting, bit shifts and masks, seeded randomness, a priority queue with a comparator, and an identity set.
>
> **Picture:** the tools on the inspectors' bench.

- **`Long.bitCount(a ^ b)`:** the Hamming distance of two 64-bit fingerprints; as I know HotSpot, it compiles to the CPU's `popcnt` instruction.
- **`x >>> (16 * c) & 0xFFFF`:** chunk c of a 64-bit value, used as a table key; `key ^ (1 << b)` is its neighbour with bit b flipped.
- **Compressed bucket arrays (`start[]`, `ids[]`):** the multi-index stores each table as offsets into one `int[]` instead of a `HashMap` of lists, which keeps 4,000,000 entries in 16 MB.
- **`Random(seed)`, `nextGaussian()`:** repeatable synthetic scores; a real system's randomness isn't the issue here.
- **`PriorityQueue` with `Comparator.comparingDouble(...).thenComparingInt(...)`:** the review queue's order, with arrival as the tie-break so it is deterministic.
- **`Collections.newSetFromMap(new IdentityHashMap<>())`:** a set of items by identity, for the age-cap order's "already decided" marks (backend Day 81).

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the sorting office's incident book.

1. **Judging a classifier by accuracy at a low base rate:** 93.4% accuracy with 12.4% precision in the run.
2. **One threshold for everything:** either most removals are wrong or most violations are missed.
3. **Reusing thresholds after a retrain or a shift in the base rate:** precision depends on both.
4. **Exact hashes only:** one re-encode slips past.
5. **Scanning the whole hash list per upload:** 234–258 µs a query against 6.06–6.87 µs with an index.
6. **A first in, first out review queue:** 18.3 million harmful views against 2.4 million when ordered by score × views.
7. **Priority without an age cap:** items waited 998 minutes.
8. **Not sampling allowed content:** missed violations are invisible otherwise.
9. **Overwriting decisions on appeal:** keep the history; an appeal adds a decision.
10. **Planning machines and forgetting people:** 5,850 reviewers against a few dozen GPUs.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the sorting office's inspection form.

- [ ] Exact and perceptual hash matching on upload, with an index for near matches.
- [ ] Two thresholds per policy and surface, set from labelled samples, versioned, re-derived after retrains.
- [ ] Review queue ordered by expected harm, re-scored as reach grows, with an age cap.
- [ ] Queues by policy area and language; reviewer exposure limits.
- [ ] Reports merged into cases; reporters weighted by track record.
- [ ] Appeals reviewed independently; decisions superseded, never overwritten.
- [ ] Precision and recall measured by sampling, including allowed content.
- [ ] A fail-open or fail-closed choice per surface, with a re-scan after outages.
- [ ] Re-scan of existing content when a hash or policy is added.
- [ ] Decision log with model version, thresholds and reviewer.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the sorting office's FAQ.

1. **How do you choose a classifier's threshold?** From a labelled sample and the costs: a high threshold for automatic removal at the precision you require, a low one below which you allow at the recall you require, and people in between.
2. **Why is accuracy a bad metric here?** With 1% violating, a model that allows everything is 99% accurate; precision and recall per policy are what matter.
3. **How do you catch re-uploads of banned images?** Perceptual hashes compared by Hamming distance, with a multi-index (or another nearest-neighbour index) so a lookup checks about a thousand candidates, not the whole list; exact hashes as a first cheap check.
4. **How many reviewers do you need?** Items in the review band plus reports, divided by items per reviewer shift, times the cover factor: 5,850 people here; the band's size is the lever.
5. **Which items should reviewers see first?** Highest expected harm: probability × expected views, re-scored as views grow, with an age cap so reports get an answer.
6. **What happens if the moderation service is down?** Per surface, hold uploads or publish and re-scan after; keep hash matching local to the upload servers so it rarely fails.
7. **How do you know what you missed?** Sample allowed content for expert review; appeals and reports show only part of it.
8. **How do you handle appeals?** A different reviewer, without the first label; a new decision that supersedes the old one; track overturn rates to fix thresholds and policies.

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the incident log.

1. **"After a new model shipped, wrongful-removal appeals tripled."** Thresholds reused from the old model; re-derive them from a labelled sample and re-review the new model's removals.
2. **"A banned video keeps coming back with small edits."** Exact hashes only, or a perceptual threshold too tight; add perceptual matching and tune it on known edited pairs.
3. **"A viral harmful post stayed up for hours while the queue was full of old spam reports."** First in, first out ordering; order by score × reach, and re-score as views grow.
4. **"Some user reports never get an answer."** Priority without an age cap; add one, and staff for it.
5. **"Upload latency doubled after the hash list grew."** A scan over the list; index it, and keep the index in memory on each matcher.
6. **"Precision looked fine in the lab but not in production."** A different base rate in production; measure on a production sample.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspectors' training day and pocket card.

- **Practice:** [Day 79 practice problems](day-79-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (precision and recall at a threshold, two thresholds from a labelled sample, Hamming matching with a multi-index, merging reports into cases, a review queue by expected harm with an age cap, and appeals that supersede decisions).
- **Quick revision:**
  - Base rate: accuracy misleads; precision and recall per policy.
  - Two thresholds: auto-remove, review, allow; the band sets the headcount.
  - Hashes: exact first, perceptual by Hamming distance, indexed by chunks (pigeonhole).
  - Queue: expected harm = probability × reach, re-scored, with an age cap.
  - Appeals supersede; sample allowed content; log every decision with its model and thresholds.
