# System Design Day 94: Dating App Swipes and Matches, like Tinder, Bumble or Hinge (9 billion swipes a day is 312,500 writes a second at the evening peak, but the interesting parts are small: deciding a match exactly once when two people like each other at the same moment, never showing someone again without storing 96 TB of "seen" sets, and choosing whom to show; in seeded runs a Bloom filter at 1% hid 181 of 20,000 unseen profiles while an undersized one hid 16,680, ranking by popularity left 95.8% of profiles never shown, and showing people who already liked you first raised matches from 3,645 to 110,039)

**Goal:**
- Design the **swipe and match** core of a dating app: build a deck of nearby profiles for a user, record each swipe (like or pass), detect a **match** when two people like each other, notify both, and never show a profile twice.
- Know the trade-offs: where to store swipes and how to look up the reverse like; check-then-write against write-then-check and why one row per pair decides; an exact "seen" set against a Bloom filter; ranking by popularity against fairness; and putting likes you already received into the deck.
- Know the numbers: swipe write rate, reverse-like lookups, storage per day, "seen" memory, and how Bloom filter size relates to the share of people wrongly hidden.
- Ready for: "Design Tinder", "How do you detect a mutual match?", "Two users like each other at the same time; what happens?", "How do you avoid showing the same profile twice?", "How do you build the deck?", "Why do some users never get matches?", "How do you shard swipes?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real dating app, its data or its ranking was involved: user counts, swipe rates, like probabilities and policies are assumptions fed to arithmetic or seeded simulations. What I say about real products (Tinder, Bumble, Hinge, their ranking, "Likes You" features, Elo-style scores) is as I know it, from public talk, not from their code.
- `SwipeEstimates` and `SwipeSim` print the same output every run: the same md5 on 6 runs (`6e5631ae` and `7584e5fa`), and the pasted outputs are a 7th.
- `SwipeBench` races two threads 20,000 times per variant and times "seen" lookups; its numbers are ranges over 7 runs (6 before the build plus the one pasted). The program stops if the `putIfAbsent` version ever gives other than exactly one match per race, or if write-then-check ever misses one.
- **The simulations (`SwipeSim`):**
  - **A, the seen filter (seed 94):** one user has swiped 10,000 of the 30,000 profiles in their area (a random choice). Each filter stores the 10,000 ids; then each of the other 20,000 ids is asked "seen?". A "yes" for an unseen id is a person this user will never be shown. The Bloom filters use the standard sizes (m = −n ln p ÷ (ln 2)², k = m ÷ n × ln 2) and double hashing on a 64-bit mix of the id; the textbook false-positive formula (1 − e^(−kn/m))^k is printed beside each.
  - **B, deck policies (seeds 9,494 and 94,000 + day):** 10,000 users in one area, each with an appeal q drawn uniformly from [0, 1). Every day, in a shuffled order, each user is shown 30 cards they haven't seen and likes a card with probability 0.6 × q², decided by a hash of the pair so **the same pair always decides the same way in every policy**. Two likes in either order make a match. 14 days. Policies: **random** unseen profiles; **popularity**: the most-liked first (likes counted at the start of each day, ties by id); **popularity + cap**: the same, but no profile is shown more than 90 times a day (3× the average); **likes-you-first**: up to 10 cards from people who already liked you, then random.
- **What I changed after a run:** in part B I first reported "the 10% most appealing users get x% of the cards shown", which hid the real effect of ranking by popularity (it barely moved, because on day 1 all counts are 0 and the order falls back to ids, so the profiles that get shown aren't the most appealing ones). I replaced it with "the most-shown 10% get x% of cards" and "x% never shown". I also fixed a format error that stopped the first run. The md5s above are from after these changes.
- **What the runs showed:**
  - **Sizing:** 104,167 swipes a second on average, 312,500 at the peak; 2.7 billion likes a day, each needing a reverse-like lookup (93,750 a second at the peak); 54 million matches a day; 675 GB of swipes a day. An exact "seen" set of 10,000 ids is about 320 KB per user, 96 TB for 300 million users; a 1% Bloom filter is 12 KB, 3.6 TB.
  - **A:** the exact set hid nobody; the 1% filter hid 181 of 20,000 unseen profiles (0.91%; formula 1.00%), the 0.1% filter 21 (0.11%), and a filter sized for 2,000 but holding 10,000 hid 16,680 (83.4%). No filter ever forgot a profile the user had seen.
  - **B:** random decks made 3,645 matches and left 58.1% of users with none; popularity ranking 4,081 matches but 96.2% with none and 95.8% of profiles **never shown**; a cap of 90 a day 3,876 matches with 65.9% never shown; likes-you-first **110,039** matches and only 9.9% with none.
  - **Timed:** when two people liked each other at the same moment, check-then-write **missed** the match in 72–150 of 20,000 races with no gap and 19,982–19,992 with a 50 µs gap; write-then-check never missed but announced it **twice** in 26–50 and 19,924–19,995; adding one row per pair with `putIfAbsent` gave exactly one match in all 20,000 every time. A `HashSet` lookup ran at 56–65 million a second and a 7-probe Bloom lookup at 42–50 million.
- It builds on Day 25 (proximity service: geohash cells), Day 13 (news feed: ranking and fan-out), Day 22 (leaderboard and top-k), Day 14 (notification system), Day 12 (chat app: what happens after a match), Day 24 (key-value store) and backend Day 49 (probabilistic data structures: Bloom filters).

---

## 1. The problem
> **In one line:** show each user nearby people they haven't seen, record every swipe at very high write rates, and turn two likes into exactly one match, quickly and fairly.
>
> **Picture:** a huge dance hall. Everyone gets a stack of cards with faces from nearby; they put each card on a "yes" or "no" pile. Whenever two people have each other on their "yes" piles, a bell must ring once, for both, and nobody should see the same face twice.

- **Users:** create a profile, set preferences (age range, distance, gender), swipe on a deck, get matched, chat.
- **The core loop:** deck → swipe → (maybe) match → notification → chat.
- **What makes it hard:** the write rate (every swipe is a write), the reverse-like lookup on every like, the "seen" set that grows forever, two simultaneous likes, and a ranking that decides who gets attention.

## 2. Key definitions
> **In one line:** swipe, like, pass, match, deck, candidate generation, ranking, seen set, Bloom filter, false positive, exposure, likes-you-first.
>
> **Picture:** the dance hall's rule book.

- **Swipe:** a decision by a **swiper** on a **target**: **like** (right) or **pass** (left). A **super like** is a like that's shown to the target.
- **Match:** both have liked each other; it unlocks chat. **Unmatch:** either removes it.
- **Deck:** the ordered list of cards a user is shown next (here 30 or 50 at a time).
- **Candidate generation:** finding people who fit both users' preferences and distance (geo cells, Day 25). **Ranking:** ordering the candidates.
- **Seen set:** everyone a user has already swiped on, to filter the deck.
- **Bloom filter:** a bit array with k hash probes per element: "definitely not seen" or "probably seen". A **false positive** here means an unseen person is wrongly filtered out, forever.
- **Exposure:** how often a profile is shown. **Likes-you-first:** placing people who already liked the user early in the deck (Tinder's and others' "Likes You" features build on this idea, as I know them).

## 3. Step 1: requirements
> **In one line:** fast decks, durable swipes, exactly one match per pair, no repeats, fair enough exposure.
>
> **Picture:** the hall manager's checklist.

- **Functional:** get a deck; swipe; on a mutual like, create the match and notify both; list matches; unmatch; undo the last swipe (paid feature in some apps); block and report.
- **Non-functional:**
  - Swipe write p99 under 100 ms; a deck in under 300 ms; a match notification within seconds.
  - A match is created **exactly once** and never missed.
  - A user is never shown someone they've swiped (a blocked user never again).
  - Swipes are durable (a like you made yesterday must still count when the other person likes you next week).
  - Privacy: who liked you is shown only by product rules; location is coarse.
- **Scale:** 75 million daily users, 120 swipes each (section 4).

## 4. Step 2: estimates
> **In one line:** 312,500 swipe writes a second at the peak and 93,750 reverse-like lookups; 675 GB a day; the seen set decides memory.
>
> **Picture:** the hall's attendance and paperwork.

```java
public class SwipeEstimates {                                                   // System Design Day 94: back-of-the-envelope numbers for a dating app's swipes and matches; every input is an assumption
    static void p(String label, String value) { System.out.printf("  %-80s %s%n", label, value); }
    public static void main(String[] a) {
        double dau = 75e6, swipesPerUser = 120, likeShare = 0.30, matchPerLike = 0.02, peakX = 3, users = 300e6, lifetimeSwipes = 10_000;
        double swipes = dau * swipesPerUser, avg = swipes / 86_400, likes = swipes * likeShare, matches = likes * matchPerLike;
        System.out.println("== Traffic (75,000,000 daily users, 120 swipes each) ==");
        p("swipes a day", String.format("%,.0f", swipes));
        p("swipes a second", String.format("%,.0f average, %,.0f at a 3x evening peak", avg, avg * peakX));
        p("likes a day (30% of swipes) = reverse-like lookups a day", String.format("%,.0f (%,.0f a second at the peak)", likes, likes / 86_400 * peakX));
        p("matches a day (2% of likes are returned)", String.format("%,.0f (%,.0f a second on average)", matches, matches / 86_400));
        p("deck requests a second at the peak (a deck of 50 cards)", String.format("%,.0f", avg * peakX / 50));
        System.out.println("\n== Storage ==");
        double rec = 25, idx = 3;
        p("one swipe: swiper 8 B + target 8 B + direction 1 B + time 8 B = 25 B, x3 with indexes", String.format("%.0f B", rec * idx));
        p("swipes stored a day", String.format("%,.0f GB", swipes * rec * idx / 1e9));
        p("left swipes kept 90 days, likes kept for good (one year shown)", String.format("%,.1f TB + %,.1f TB", swipes * (1 - likeShare) * rec * idx * 90 / 1e12, likes * rec * idx * 365 / 1e12));
        System.out.println("\n== The \"already seen\" set (10,000 swipes per user over their lifetime) ==");
        double exactBytes = lifetimeSwipes * 8 * 4;                               // 8-byte ids, about 4x overhead in a hash set or index
        double m1 = -lifetimeSwipes * Math.log(0.01) / (Math.log(2) * Math.log(2)), m01 = -lifetimeSwipes * Math.log(0.001) / (Math.log(2) * Math.log(2));
        p("exact set per user (8 B ids, ~4x overhead)", String.format("%,.0f KB; %,.1f TB for 300,000,000 users", exactBytes / 1e3, exactBytes * users / 1e12));
        p("Bloom filter per user at 1% false positives (m = -n ln p / (ln 2)^2 bits)", String.format("%,.0f bits = %,.1f KB, k = %.0f hashes; %,.1f TB in all", m1, m1 / 8e3, Math.round(m1 / lifetimeSwipes * Math.log(2)) * 1.0, m1 / 8 * users / 1e12));
        p("Bloom filter per user at 0.1% false positives", String.format("%,.0f bits = %,.1f KB, k = %.0f; %,.1f TB in all", m01, m01 / 8e3, Math.round(m01 / lifetimeSwipes * Math.log(2)) * 1.0, m01 / 8 * users / 1e12));
        p("a 1% filter hides 1 in 100 unseen profiles for good: in a town of 30,000 profiles", String.format("%,.0f people never shown to a user who swiped 10,000", (30_000 - lifetimeSwipes) * 0.01));
    }
}
```

Real output (JDK 21):

```text
== Traffic (75,000,000 daily users, 120 swipes each) ==
  swipes a day                                                                     9,000,000,000
  swipes a second                                                                  104,167 average, 312,500 at a 3x evening peak
  likes a day (30% of swipes) = reverse-like lookups a day                         2,700,000,000 (93,750 a second at the peak)
  matches a day (2% of likes are returned)                                         54,000,000 (625 a second on average)
  deck requests a second at the peak (a deck of 50 cards)                          6,250

== Storage ==
  one swipe: swiper 8 B + target 8 B + direction 1 B + time 8 B = 25 B, x3 with indexes 75 B
  swipes stored a day                                                              675 GB
  left swipes kept 90 days, likes kept for good (one year shown)                   42.5 TB + 73.9 TB

== The "already seen" set (10,000 swipes per user over their lifetime) ==
  exact set per user (8 B ids, ~4x overhead)                                       320 KB; 96.0 TB for 300,000,000 users
  Bloom filter per user at 1% false positives (m = -n ln p / (ln 2)^2 bits)        95,851 bits = 12.0 KB, k = 7 hashes; 3.6 TB in all
  Bloom filter per user at 0.1% false positives                                    143,776 bits = 18.0 KB, k = 10; 5.4 TB in all
  a 1% filter hides 1 in 100 unseen profiles for good: in a town of 30,000 profiles 200 people never shown to a user who swiped 10,000
```

- **Writes dominate:** 104,167 swipes a second on average. Each like also needs one point read ("has the target liked me?"), 93,750 a second at the peak, and a match write 625 times a second on average.
- **Passes are most of the volume (70%)** and matter only for "don't show again"; they can expire after 90 days (42.5 TB) or live only in the seen filter. Likes are kept (73.9 TB a year here), because they can turn into matches much later.
- **The seen set:** at 10,000 swipes per user, exact sets cost about 96 TB for 300 million users (an assumption: most users swipe far fewer); Bloom filters 3.6 TB at 1% and 5.4 TB at 0.1%. The price of 1% is concrete: 200 people in a town of 30,000 a heavy user will never see.

## 5. Step 3: the API
> **In one line:** get a deck, post a swipe, get matches; the swipe response says whether it matched.
>
> **Picture:** the hall's three counters.

- `GET /v1/deck?limit=50` → `200 {cards: [{userId, photos, age, distanceKm, ...}], cursor}`. The server remembers which cards it handed out (so a re-request doesn't repeat them).
- `POST /v1/swipes` `{targetId, direction: "like"|"pass"|"superlike", deckToken, idempotencyKey}` → `200 {match: {matchId, with} | null}`. Repeating the same key returns the same answer.
- `GET /v1/matches?cursor=` → matches, newest first. `DELETE /v1/matches/{id}` → unmatch.
- `POST /v1/swipes/undo` → undo the last swipe if allowed (it must also undo its effect on the seen set and on any match).
- **Match notification:** a push and an in-app event to **both** users, from the match service, never from the swipe request of only one of them.

## 6. Step 4: the data model
> **In one line:** swipes partitioned so the reverse like is one read, one row per matched pair, a seen filter per user, and geo cells for candidates.
>
> **Picture:** the piles, the bell register, and each dancer's memory.

- **`likes`** (wide-column or sharded SQL): key `(targetId, swiperId)` → `time, kind`. Partitioned by **target**, so "who liked me?" (for likes-you-first) is one partition scan, and the reverse check for a like A → B is the point read `(A, B)` on A's partition: has B liked A?
- **`passes`:** `(swiperId, targetId, time)` with a 90-day TTL, or folded into the seen filter only.
- **`matches`:** key `(min(a, b), max(a, b))` → `matchId, createdAt, status`. **One row per pair:** creating it with "insert if absent" is what makes the match exactly-once (section 11).
- **`user_matches`:** `(userId, createdAt, matchId)`, for listing matches; written by the match service for both users.
- **`seen`:** per user, a Bloom filter (12–18 KB) in a cache, rebuilt from swipe logs if lost, plus the last few hundred swipes exactly (so a fresh swipe is filtered even before the filter is updated).
- **`profiles` and `geo_cells`:** profiles indexed by geohash cell (Day 25) with preference fields for filtering; a score per profile for ranking.

## 7. Step 5: the high-level design
> **In one line:** a deck service that gathers, filters and ranks candidates; a swipe service that writes likes and checks the reverse; a match service that creates the pair row once and notifies; and offline jobs for scores.
>
> **Picture:** the card dealer, the pile keeper, the bell ringer and the statistician.

1. **Deck service:** reads the user's preferences and cell; pulls candidates from nearby cells (expanding the radius if too few); removes blocked and **seen** profiles (Bloom filter plus recent exact list); injects some people who already liked the user (likes-you-first); ranks the rest by a score mixing appeal, activity, recency and an **exposure budget**; caches a deck of 50–100 per user.
2. **Swipe service:** validates the deck token, writes the swipe (like or pass) idempotently, adds the target to the seen filter, and on a like **after the write** reads the reverse like.
3. **Match service:** if the reverse like exists, `insert-if-absent` the pair row `(min, max)`; only the request whose insert succeeds publishes `MatchCreated` (through an outbox) to notifications and chat.
4. **Notification and chat:** push to both users; open a conversation (Day 12).
5. **Offline:** daily jobs compute appeal and activity scores, detect fake accounts and bots (swiping right on everyone, at machine speed), and rebuild seen filters from the swipe log.

## 8. Deep dive: the seen set
> **In one line:** an exact set is big; a Bloom filter is about 27 times smaller here (12 KB against 320 KB) and never forgets a seen person, but it hides a fixed share of unseen people, and an undersized one hides most of them.
>
> **Picture:** a bouncer with a guest list against a bouncer with a smudged stamp pad: the stamp pad never lets a stamped guest back in, but sometimes turns away someone who was never stamped.

```java
import java.util.*;

public class SwipeSim {                                                         // System Design Day 94: seeded simulations of the "already seen" filter and of deck policies
    static long mix(long z) { z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }

    // ---------- A Bloom filter: m bits, k probes by double hashing ----------
    static final class Bloom {
        final long[] bits; final int m, k;
        Bloom(int m, int k) { this.m = m; this.k = k; bits = new long[(m + 63) / 64]; }
        int probe(long id, int i) { long h1 = mix(id), h2 = mix(id ^ 0x5DEECE66DL) | 1; return (int) Long.remainderUnsigned(h1 + i * h2, m); }
        void add(long id) { for (int i = 0; i < k; i++) { int b = probe(id, i); bits[b >>> 6] |= 1L << b; } }
        boolean mightContain(long id) { for (int i = 0; i < k; i++) { int b = probe(id, i); if ((bits[b >>> 6] & (1L << b)) == 0) return false; } return true; }
    }
    static int bitsFor(int n, double p) { return (int) Math.ceil(-n * Math.log(p) / (Math.log(2) * Math.log(2))); }
    static int hashesFor(int n, int m) { return Math.max(1, (int) Math.round((double) m / n * Math.log(2))); }

    static void partA() {
        System.out.println("== A. The \"already seen\" filter: one user swiped 10,000 of 30,000 local profiles (seed 94) ==");
        Random r = new Random(94); int pool = 30_000, seen = 10_000;
        int[] ids = new int[pool]; for (int i = 0; i < pool; i++) ids[i] = 1_000_000 + i;
        for (int i = pool - 1; i > 0; i--) { int j = r.nextInt(i + 1); int t = ids[i]; ids[i] = ids[j]; ids[j] = t; }
        Set<Long> exact = new HashSet<>(); for (int i = 0; i < seen; i++) exact.add((long) ids[i]);
        int exactWrong = 0; for (int i = seen; i < pool; i++) if (exact.contains((long) ids[i])) exactWrong++;
        System.out.printf("  %-44s %9s bits  %6s  wrongly hidden %,5d of 20,000 unseen (%.2f%%)%n", "exact set", "-", "-", exactWrong, 0.0);
        Object[][] cfg = {{"Bloom sized for 10,000 at 1%", bitsFor(seen, 0.01)}, {"Bloom sized for 10,000 at 0.1%", bitsFor(seen, 0.001)}, {"Bloom sized for 2,000 at 1%, holding 10,000", bitsFor(2_000, 0.01)}};
        for (Object[] c : cfg) {
            int m = (Integer) c[1], k = hashesFor(c[0].toString().contains("2,000") ? 2_000 : seen, m); Bloom b = new Bloom(m, k);
            for (int i = 0; i < seen; i++) b.add(ids[i]);
            int missed = 0; for (int i = 0; i < seen; i++) if (!b.mightContain(ids[i])) missed++;
            if (missed != 0) throw new AssertionError("a Bloom filter forgot an element");
            int wrong = 0; for (int i = seen; i < pool; i++) if (b.mightContain(ids[i])) wrong++;
            double formula = Math.pow(1 - Math.exp(-(double) k * seen / m), k);
            System.out.printf("  %-44s %,9d bits  k = %2d  wrongly hidden %,5d of 20,000 unseen (%.2f%%; formula %.2f%%)%n", c[0], m, k, wrong, 100.0 * wrong / (pool - seen), 100 * formula);
        }
        System.out.println("  every filter answered \"seen\" for all 10,000 profiles really seen (no false negatives)");
    }

    // ---------- B. Deck policies over 14 days ----------
    static final int N = 10_000, CARDS = 30, DAYS = 14, CAP = 90, LYF = 10;
    static double[] q = new double[N];
    static boolean likes(int v, int t) { double u = (mix(((long) v << 32) ^ t ^ 0x1234567L) >>> 11) / (double) (1L << 53); return u < 0.6 * q[t] * q[t]; }   // the same pair always decides the same way
    static String runPolicy(String policy) {
        BitSet seen = new BitSet(N * N), liked = new BitSet(N * N); int[] likesIn = new int[N], matches = new int[N]; long[] impressions = new long[N]; List<List<Integer>> likers = new ArrayList<>();
        for (int i = 0; i < N; i++) likers.add(new ArrayList<>());
        long totalMatches = 0;
        for (int day = 0; day < DAYS; day++) {
            Integer[] order = new Integer[N]; for (int i = 0; i < N; i++) order[i] = i;
            Integer[] pop = order.clone(); Arrays.sort(pop, (x, y) -> likesIn[x] != likesIn[y] ? Integer.compare(likesIn[y], likesIn[x]) : Integer.compare(x, y));
            Random dr = new Random(94_000 + day); List<Integer> viewers = new ArrayList<>(Arrays.asList(order)); Collections.shuffle(viewers, dr);
            int[] today = new int[N];
            for (int v : viewers) {
                Random rr = new Random(mix(day * 1_000_003L + v)); List<Integer> deck = new ArrayList<>();
                if (policy.equals("likes-you-first")) for (int t : likers.get(v)) { if (deck.size() >= LYF) break; if (!seen.get(v * N + t) && !deck.contains(t)) deck.add(t); }
                if (policy.startsWith("popularity")) {
                    for (int i = 0; i < N && deck.size() < CARDS; i++) { int t = pop[i]; if (t == v || seen.get(v * N + t)) continue; if (policy.endsWith("cap") && today[t] >= CAP) continue; deck.add(t); }
                } else {
                    for (int tries = 0; deck.size() < CARDS && tries < 1_000; tries++) { int t = rr.nextInt(N); if (t == v || seen.get(v * N + t) || deck.contains(t)) continue; deck.add(t); }
                }
                for (int t : deck) {
                    seen.set(v * N + t); impressions[t]++; today[t]++;
                    if (likes(v, t)) {
                        liked.set(v * N + t); likesIn[t]++; likers.get(t).add(v);
                        if (liked.get(t * N + v)) { matches[v]++; matches[t]++; totalMatches++; }
                    }
                }
            }
        }
        Integer[] byQ = new Integer[N]; for (int i = 0; i < N; i++) byQ[i] = i; Arrays.sort(byQ, (x, y) -> Double.compare(q[y], q[x]));
        long allImp = 0, topLikes = 0, allLikes = 0; for (int i = 0; i < N; i++) { allImp += impressions[i]; allLikes += likesIn[i]; } for (int i = 0; i < N / 10; i++) topLikes += likesIn[byQ[i]];
        int zero = 0; for (int x : matches) if (x == 0) zero++;
        int[] sm = matches.clone(); Arrays.sort(sm); int zeroBottomHalf = 0; for (int i = N / 2; i < N; i++) if (matches[byQ[i]] == 0) zeroBottomHalf++;
        long[] si = impressions.clone(); Arrays.sort(si); long mostShown = 0; for (int i = N - N / 10; i < N; i++) mostShown += si[i]; int never = 0; for (long x : impressions) if (x == 0) never++;
        return String.format("  %-17s matches %,7d | no match %5.1f%% (bottom half by appeal %5.1f%%) | median %2d | most-shown 10%% get %5.1f%% of cards, %5.1f%% never shown | top 10%% by appeal get %4.1f%% of likes", policy, totalMatches, 100.0 * zero / N, 100.0 * zeroBottomHalf / (N / 2), sm[N / 2], 100.0 * mostShown / allImp, 100.0 * never / N, 100.0 * topLikes / allLikes);
    }
    static void partB() {
        System.out.println("\n== B. Deck policies: 10,000 users, 30 cards a day each, 14 days (seed 94) ==");
        Random r = new Random(9_494); for (int i = 0; i < N; i++) q[i] = r.nextDouble();
        System.out.println("  appeal q is uniform in [0, 1); a viewer likes a card with probability 0.6 x q^2 (the same pair always decides the same way)");
        for (String p : new String[]{"random", "popularity", "popularity + cap", "likes-you-first"}) System.out.println(runPolicy(p));
    }
    public static void main(String[] a) { partA(); partB(); }
}
```

Real output (JDK 21):

```text
== A. The "already seen" filter: one user swiped 10,000 of 30,000 local profiles (seed 94) ==
  exact set                                            - bits       -  wrongly hidden     0 of 20,000 unseen (0.00%)
  Bloom sized for 10,000 at 1%                    95,851 bits  k =  7  wrongly hidden   181 of 20,000 unseen (0.91%; formula 1.00%)
  Bloom sized for 10,000 at 0.1%                 143,776 bits  k = 10  wrongly hidden    21 of 20,000 unseen (0.11%; formula 0.10%)
  Bloom sized for 2,000 at 1%, holding 10,000     19,171 bits  k =  7  wrongly hidden 16,680 of 20,000 unseen (83.40%; formula 83.19%)
  every filter answered "seen" for all 10,000 profiles really seen (no false negatives)

== B. Deck policies: 10,000 users, 30 cards a day each, 14 days (seed 94) ==
  appeal q is uniform in [0, 1); a viewer likes a card with probability 0.6 x q^2 (the same pair always decides the same way)
  random            matches   3,645 | no match  58.1% (bottom half by appeal  84.6%) | median  0 | most-shown 10% get  10.9% of cards,   0.0% never shown | top 10% by appeal get 27.0% of likes
  popularity        matches   4,081 | no match  96.2% (bottom half by appeal  97.0%) | median  0 | most-shown 10% get 100.0% of cards,  95.8% never shown | top 10% by appeal get 27.7% of likes
  popularity + cap  matches   3,876 | no match  77.9% (bottom half by appeal  88.2%) | median  0 | most-shown 10% get  30.0% of cards,  65.9% never shown | top 10% by appeal get 25.8% of likes
  likes-you-first   matches 110,039 | no match   9.9% (bottom half by appeal  19.8%) | median 19 | most-shown 10% get  10.9% of cards,   0.0% never shown | top 10% by appeal get 26.6% of likes
```

- **Part A, sized correctly:** measured 0.91% and 0.11% against the formula's 1.00% and 0.10%: the formula is a good planning tool.
- **No false negatives:** all 10,000 seen profiles were reported as seen by every filter, so nobody is shown twice.
- **Undersized:** a filter planned for 2,000 swipes but holding 10,000 hid 83.4% of the unseen people. Heavy users outgrow their filter, so **resize** (rebuild a bigger filter from the swipe log when the count passes the planned n) or use a scalable Bloom filter (a chain of filters with growing sizes).
- **Undo and unblock:** Bloom filters can't delete. Keep the recent swipes exactly (undo works on those), or use a counting filter or a cuckoo filter if deletes matter.
- **Hybrid:** recent swipes exact (fast-changing, small), older ones in the filter; and some apps let old passes come back after months, which an expiring filter or rebuilds can do.

## 9. Deep dive: building the deck, and who gets seen
> **In one line:** candidates come from geo cells and preferences; how you rank them decides how many matches happen and who gets none.
>
> **Picture:** the card dealer can deal at random, deal the most popular faces to everyone, cap how often a face is dealt, or first deal you the people who already said yes to you.

- **Popularity alone is a feedback loop:** in part B the most-liked profiles were shown first; on day 1 all counts were 0, so the order fell back to ids, those first profiles collected the likes, and they stayed on top. **95.8% of profiles were never shown** and 96.2% of users got no match. Nothing about appeal decided who won; being shown early did.
- **A cap spreads exposure:** at most 90 showings a day per profile left 65.9% never shown and 77.9% without a match: better, not good. Real systems spread exposure deliberately (a budget per profile, boosts for new profiles, decay of old popularity).
- **Likes-you-first changed everything here:** a match needs **both** people to see each other. With random decks, the chance that B is ever shown A in 14 days is about 420 ÷ 10,000 = 4%, so most likes are never returned or rejected; they're never seen. Putting likers early made 110,039 matches against 3,645, and cut users without a match from 58.1% to 9.9%.
- **Caveats of the model:** one area, uniform appeal, likes depend only on the target, everyone swipes 30 a day, no genders or preferences. It shows the mechanisms (exposure, reciprocity), not real numbers.
- **What real apps add (as I know them):** desirability scores (Tinder once described an Elo-like score), activity and recency (don't show inactive users), distance, preference compatibility, and limits on likes per day so likes carry signal.

## 10. Deep dive: shards and the reverse lookup
> **In one line:** partition likes by target so the reverse check is one read on the swiper's own partition; partition passes by swiper; match rows by the pair.
>
> **Picture:** each dancer keeps a box of the "yes" cards others gave them; to check "did B say yes to me?", A looks only in A's own box.

- **The reverse check for A → B:** "is there a like B → A?" With likes keyed by `(target, swiper)`, that's row `(A, B)` in **A's** partition, which is also where "who liked A?" lives. The new like A → B is written to **B's** partition.
- **So the write and the check touch two partitions.** That's why the order (write first, then check) and a consistent read matter (section 11): B's check of A's partition must see A's like if A's write finished first.
- **Hot users:** very popular profiles receive millions of likes; their partition grows. Split by `(target, bucket)` with buckets as the key's suffix, and read likes-you-first from a capped, sampled list.
- **Throughput:** 312,500 writes a second at the peak is about 32 nodes' worth of writes at an assumed 10,000 writes a second per node, and about 94 with three replicas of every write.

## 11. Deep dive: two likes at the same moment, timed
> **In one line:** check-then-write can miss a match, write-then-check can announce it twice, and one row per pair with insert-if-absent gives exactly one.
>
> **Picture:** two people drop "yes" cards in each other's boxes at the same instant; each then rings the bell if they see the other's card, or if they saw it before dropping theirs.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class SwipeBench {                                                       // System Design Day 94, timed: two people like each other at the same moment; and the cost of a seen check
    static final int ROUNDS = 20_000;
    static void spin(long ns) { long end = System.nanoTime() + ns; while (System.nanoTime() < end) Thread.onSpinWait(); }
    static long key(long from, long to) { return from << 32 | to; }
    // returns {missed, exactly one, duplicate} over ROUNDS races
    static int[] race(String mode, long gapNs) throws Exception {
        ConcurrentHashMap<Long, Boolean> likes = new ConcurrentHashMap<>(); ConcurrentHashMap<Long, Boolean> matchRows = new ConcurrentHashMap<>();
        AtomicIntegerArray made = new AtomicIntegerArray(ROUNDS); CyclicBarrier start = new CyclicBarrier(2);
        Runnable[] side = new Runnable[2];
        for (int s = 0; s < 2; s++) {
            final int me = s;
            side[s] = () -> {
                try {
                    for (int r = 0; r < ROUNDS; r++) {
                        long a = 2L * r + me, b = 2L * r + (1 - me);                 // a likes b
                        start.await();
                        boolean match;
                        if (mode.equals("check-then-put")) { match = likes.containsKey(key(b, a)); spin(gapNs); likes.put(key(a, b), true); }
                        else { likes.put(key(a, b), true); spin(gapNs); match = likes.containsKey(key(b, a)); }
                        if (match && mode.equals("put-then-check + putIfAbsent")) match = matchRows.putIfAbsent(key(Math.min(a, b), Math.max(a, b)), true) == null;   // one row per pair decides
                        if (match) made.incrementAndGet(r);
                    }
                } catch (Exception e) { throw new RuntimeException(e); }
            };
        }
        Thread t0 = new Thread(side[0]), t1 = new Thread(side[1]); t0.start(); t1.start(); t0.join(); t1.join();
        int[] c = new int[3]; for (int r = 0; r < ROUNDS; r++) c[made.get(r)]++;
        if (mode.endsWith("putIfAbsent") && c[1] != ROUNDS) throw new AssertionError("putIfAbsent version was not exact: " + Arrays.toString(c));
        if (mode.equals("put-then-check") && c[0] != 0) throw new AssertionError("put-then-check missed a match");
        return c;
    }
    public static void main(String[] args) throws Exception {
        System.out.println("== 1. A likes B while B likes A, 20,000 races on 2 threads (missed / one match / two matches) ==");
        for (long gap : new long[]{0, 50_000})
            for (String mode : new String[]{"check-then-put", "put-then-check", "put-then-check + putIfAbsent"}) {
                int[] c = race(mode, gap);
                System.out.printf("  %-30s gap %2d us: missed %,6d | one %,6d | two %,6d%n", mode, gap / 1000, c[0], c[1], c[2]);
            }
        System.out.println("== 2. Seen checks: 10,000 swiped ids, 2,000,000 lookups (half seen), best of 3 ==");
        Random r = new Random(94); long[] seen = new long[10_000]; for (int i = 0; i < seen.length; i++) seen[i] = 1_000_000L + r.nextInt(30_000);
        HashSet<Long> hs = new HashSet<>(); for (long x : seen) hs.add(x);
        SwipeSim.Bloom bl = new SwipeSim.Bloom(SwipeSim.bitsFor(10_000, 0.01), 7); for (long x : seen) bl.add(x);
        long[] qs = new long[2_000_000]; for (int i = 0; i < qs.length; i++) qs[i] = i % 2 == 0 ? seen[r.nextInt(seen.length)] : 2_000_000L + r.nextInt(1_000_000);
        double bestH = Double.MAX_VALUE, bestB = Double.MAX_VALUE; long sink = 0;
        for (int rep = 0; rep < 3; rep++) {
            long t0 = System.nanoTime(); for (long x : qs) if (hs.contains(x)) sink++; bestH = Math.min(bestH, (System.nanoTime() - t0) / 1e9);
            t0 = System.nanoTime(); for (long x : qs) if (bl.mightContain(x)) sink++; bestB = Math.min(bestB, (System.nanoTime() - t0) / 1e9);
        }
        System.out.printf("  HashSet<Long>.contains %.1f M/s | Bloom (7 probes) %.1f M/s | (hits counted: %,d)%n", qs.length / bestH / 1e6, qs.length / bestB / 1e6, sink);
    }
}
```

Real output (JDK 21):

```text
== 1. A likes B while B likes A, 20,000 races on 2 threads (missed / one match / two matches) ==
  check-then-put                 gap  0 us: missed     83 | one 19,917 | two      0
  put-then-check                 gap  0 us: missed      0 | one 19,973 | two     27
  put-then-check + putIfAbsent   gap  0 us: missed      0 | one 20,000 | two      0
  check-then-put                 gap 50 us: missed 19,990 | one     10 | two      0
  put-then-check                 gap 50 us: missed      0 | one      9 | two 19,991
  put-then-check + putIfAbsent   gap 50 us: missed      0 | one 20,000 | two      0
== 2. Seen checks: 10,000 swiped ids, 2,000,000 lookups (half seen), best of 3 ==
  HashSet<Long>.contains 60.3 M/s | Bloom (7 probes) 48.2 M/s | (hits counted: 6,013,515)
```

| Measured (7 runs, of 20,000 races) | missed | two matches |
|---|---|---|
| check-then-write, no gap | 72–150 | 0 |
| check-then-write, 50 µs gap | 19,982–19,992 | 0 |
| write-then-check, no gap | 0 | 26–50 |
| write-then-check, 50 µs gap | 0 | 19,924–19,995 |
| write-then-check + one pair row (`putIfAbsent`) | 0 | 0 |

- **Check-then-write misses:** both check (no like yet), then both write; nobody rings the bell, and the match is lost until one of them swipes again (never, since they've been filtered out of each other's decks). With a 50 µs gap between the steps, a stand-in for a network round trip, almost every simultaneous race missed.
- **Write-then-check never misses:** whichever check runs second must see the other's write (in one consistent map; across partitions you need read-after-write consistency). But both checks can see both writes, and both send a match.
- **One row per pair decides:** both requests try to insert `(min(a, b), max(a, b))`; exactly one succeeds and publishes the match. Measured: 20,000 of 20,000 every time, with and without the gap.
- **In a database:** `INSERT … ON CONFLICT DO NOTHING` (or a conditional put in a wide-column store) on the pair key, and only the request whose insert affected a row notifies.
- **The seen check is cheap either way:** a `HashSet` lookup ran at 56–65 M/s and a 7-probe Bloom lookup at 42–50 M/s in one thread; the Bloom filter's point is memory, not speed.

## 12. Deep dive: abuse and quality
> **In one line:** bots swipe right on everyone; fake profiles harvest matches; limits and signals keep likes meaningful.
>
> **Picture:** dancers who say yes to every card devalue the bell.

- **Right-swipe-all bots and spammers:** detect like rates near 100% at machine speed; limit likes per day; down-rank profiles whose matches never reply.
- **Fake profiles:** photo verification, device and phone checks (Day 93), reports and blocks.
- **Scraping:** rate-limit deck requests; coarse distances (rounded, with noise) so location can't be triangulated.
- **Block:** a block must remove both from each other's decks, matches and chats immediately, and be stored exactly (never in a Bloom filter).

## 13. Failures
> **In one line:** lost swipes, a lost seen cache, a match event lost on the way to notifications, a slow region.
>
> **Picture:** what happens when a pile tips over.

- **Swipe service crash after the like write, before the check:** the like is stored; the match is found when the other person's like arrives (their check sees this like), or by a periodic reconciliation job that looks for mutual likes without a match row.
- **Match row written, notification lost:** publish through an outbox in the same transaction as the row; the publisher retries.
- **Seen cache lost:** rebuild from the swipe log; meanwhile use the recent exact list and accept a few repeats rather than blocking the deck.
- **Deck cache stale:** a profile that was deleted or blocked appears; check at swipe time and skip.
- **Cross-region users:** a user travelling sees decks from a new region; swipes go to the home region's partitions or are replicated; the pair row must be decided in one place (the pair's home region).

## 14. Java built-ins used today, explained
> **In one line:** `ConcurrentHashMap.putIfAbsent`, `BitSet`, `long[]` bit arrays, `Long.remainderUnsigned`, `CyclicBarrier`, `AtomicIntegerArray`, `HashSet`, and a 64-bit mix.
>
> **Picture:** the tools in the bell ringer's kit.

- **`ConcurrentHashMap.putIfAbsent(k, v)`:** atomically inserts if absent and returns null, else returns the existing value; O(1) average. The pair row in memory. A simple equivalent: `synchronized V putIfAbsent(K k, V v) { V old = map.get(k); if (old == null) map.put(k, v); return old; }`.
- **`BitSet`:** a growable bit array backed by `long[]`; `get`/`set` O(1). Part B uses one of 100 million bits (12.5 MB) for "has v seen t".
- **Bloom bits in a `long[]`:** bit b is `bits[b >>> 6] & (1L << b)` (the shift uses only the low 6 bits of b). A simple equivalent of the filter: `add`: for i in 0..k−1 set bit (h1 + i·h2) mod m; `mightContain`: all k bits set.
- **`Long.remainderUnsigned(x, m)`:** the remainder treating x as unsigned, so a negative hash never gives a negative index.
- **The 64-bit mix (SplitMix64's finaliser):** spreads ids that differ by 1 into unrelated bit patterns; cheap and good enough for Bloom probes, not for security.
- **`CyclicBarrier(2)`:** both threads wait at the start of every race, so they really run together. **`AtomicIntegerArray`:** one counter per race, incremented by either thread.

## 15. Common mistakes
> **In one line:** the classic race, the forever-growing seen set, and ranking that feeds itself.
>
> **Picture:** the hall's usual mishaps.

- Checking for the reverse like **before** writing your own (misses matches: 19,982–19,992 of 20,000 with a 50 µs gap).
- Notifying from both swipe requests without a pair row (double notifications: 19,924–19,995 of 20,000).
- Keying matches by `(a, b)` in swipe order, so `(a, b)` and `(b, a)` are two rows.
- A seen filter sized for an average user (heavy users' filters fill up: 83.4% hidden in part A).
- Keeping blocks only in a Bloom filter: blocks must be exact, listable and removable (unblock), which a Bloom filter can't do.
- Ranking purely by popularity (95.8% never shown in part B).
- Treating "no match" as "nobody liked you" when the real cause was that the likers were never shown to you.
- Exact distances in the API (location triangulation).

## 16. Every-corner checklist
> **In one line:** what to test before launch.
>
> **Picture:** the inspector's list for the dance hall.

- [ ] Two simultaneous likes: exactly one match, both notified.
- [ ] A like, then a crash before the check: the match still appears later.
- [ ] The same swipe sent twice (retry): one swipe, at most one match.
- [ ] Undo after a match (must unmatch, or forbid undo).
- [ ] A user with 50,000 swipes: filter resized, deck still non-empty.
- [ ] Block during an open deck: the blocked user disappears everywhere.
- [ ] Deleted accounts in decks and in likes-you-first.
- [ ] Very popular profiles: partition size and likes-you-first sampling.
- [ ] Travel: decks from the new location, swipes and matches still consistent.
- [ ] Empty area: radius expansion and an honest "no one new nearby".

## 17. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How do you detect a match?** On a like A → B, write it first, then read "did B like A?"; if yes, insert the pair row `(min, max)` if absent; only the successful inserter notifies.
2. **Why write first?** So that of two simultaneous likes, the later check sees the earlier write; checking first can miss the match (72–150 of 20,000 even with no gap here).
3. **Why a pair row?** Write-then-check can make both sides see a match; one row per pair makes exactly one of them win.
4. **How do you shard swipes?** Likes by target, so "who liked me" and the reverse check are on the user's own partition; passes by swiper; matches by pair.
5. **How do you avoid repeats?** A per-user seen filter (a Bloom filter at 0.1–1%, resized as it grows) plus recent swipes exactly.
6. **What does a Bloom false positive mean here?** An unseen person is hidden forever; budget it (1% of 20,000 unseen = about 200 people).
7. **How do you build the deck?** Geo cells and preferences for candidates; remove seen and blocked; inject likers; rank by a score with exposure limits; cache 50–100 cards.
8. **Why do many users get no matches?** Exposure: if they're rarely shown, or their likers are never shown to them. Likes-you-first and exposure budgets fix much of it (9.9% against 58.1% without a match here).
9. **What's the write rate?** About 100,000 swipes a second on average, 300,000 at the peak, for 75 million daily users at 120 swipes.
10. **What happens if the notification fails?** The match row and an outbox event are written together; the publisher retries; a reconciliation job finds mutual likes without a match.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Users report matching twice with the same person."** No pair row, or a key in swipe order; use `(min, max)` with insert-if-absent.
2. **"Users say they liked each other but never matched."** Check-then-write, or the check reads a stale replica; write first and read consistently, and run reconciliation.
3. **"Heavy users run out of profiles in big cities."** Their seen filters are full of false positives; resize filters by actual count.
4. **"A few profiles get millions of likes and their partition is hot."** Bucket the partition; sample their likes-you-first list.
5. **"New users get no attention."** Popularity ranking; add a new-user boost and exposure budgets.
6. **"Match rate fell after a ranking change."** Likers are shown later or not at all; measure the share of likes that are ever seen by their target.
7. **"Someone found a user's home from the distance shown."** Exact distances; round and add noise, and limit deck requests.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-94-practice-problems.md](day-94-practice-problems.md): estimates, design changes, and six Java problems (Bloom sizing, match detection with a pair row, a seen filter with recent exact swipes, a deck with likes-you-first and exposure caps, geohash cell neighbours, and reconciliation of mutual likes).
- **Quick revision:**
  - 75 M daily users × 120 swipes = 9 B a day = 104 k/s, 312 k/s at the peak; 2.7 B likes need a reverse read each.
  - Likes by target, passes by swiper (TTL), matches by `(min, max)`.
  - Write the like, then check the reverse, then insert the pair row if absent; only the winner notifies.
  - Seen: Bloom filter m = −n ln p ÷ (ln 2)², k = m ÷ n × ln 2; never forgets, hides p of unseen; resize as n grows.
  - Ranking by popularity starves most profiles; cap exposure, boost new users, put likers first.
  - Here: Bloom 1% hid 181 of 20,000 (formula 1.00%); undersized 16,680; popularity never showed 95.8%; likes-you-first 110,039 vs 3,645 matches; pair row exact on 20,000 of 20,000.
