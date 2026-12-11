# System Design Day 123: Centralised College Seat Allocation in Rounds: Ranks, Category Seats, Deferred Acceptance and Freeze/Float/Slide, like India's JoSAA counselling

**Goal:**
- Design the system end to end: **choice filling** (each candidate lists programs in order), **mock allocations**, the **allocation run** for each round, publishing **results**, **seat acceptance** (fee, documents), the candidate's answer (**freeze, float, slide or withdraw**), and the next round, for a few lakh candidates and about 60,000 seats.
- Understand the core idea: the allocation is **one algorithm over all candidates at once**, not first-come-first-served. **Deferred acceptance** (candidates "propose" down their lists, each seat pool keeps its best candidates so far) gives every candidate the best seat they can have **without anyone with a better rank being refused that seat**. With one exam rank it is the same as letting candidates pick **in rank order** (serial dictatorship).
- Know the trade-offs: one big batch vs live booking; rounds vs one shot; a candidate's choices fixed for the round vs changeable; category seats tried after OPEN seats; what the rules between rounds must promise (**nobody moves down**) and what that requires (**lists may only shrink**).
- Know the numbers: 2 lakh candidates, 62,000 seats, 80 choices each, 1.2 million saves (15 a second in the busiest hour), at most 32 million proposals per run (about 1.6 s at an assumed 50 ns each), 2,400 result views a second at 10:00.
- Ready for: "Design an admission counselling system", "Why not first come, first served?", "What is a stable matching?", "How do category seats work?", "What does float or slide mean for the algorithm?", "How do you make results day survive?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- No real counselling data was used:
  - **The rules are my own example rules,** a simplification of how I remember JoSAA working (from memory): ranks by score, ties broken by the lower candidate id (the real tie-break rules use subject marks and age, from memory); four categories GEN, OBC, SC, ST with 50 / 27 / 15 / 8% of each program's seats (the real matrix has more categories, EWS, gender pools and PwD seats); a category candidate is tried for the OPEN seat of a program before the category seat; after each round: freeze, float, slide or withdraw.
  - The sizes in the estimates (2 lakh candidates, 62,000 seats, 80 choices, 6 saves) are my assumptions, near public figures I remember.
- `SeatEst` and `SeatSim` print the same output every run: the same md5 on 6 runs (`251490e9` and `0aff1554`), and the pasted outputs are a 7th run.
- **The simulation (`SeatSim`), with its checks:** 20,000 candidates (scores 0–2,999, so 19,975 share a score with someone and the tie-break really matters), 120 programs in 30 institutes, 5,673 seats, 1–40 choices each (409,559 in all), three rounds with random answers between rounds. After every round, **checks recomputed from scratch**:
  - **capacity** (against the real seat matrix), **eligibility** (category seats only to that category), **the seat is on the candidate's list**;
  - **stability:** no candidate prefers a seat pool (in the rule's order, OPEN before category) that has a free seat or holds someone with a worse rank for that pool;
  - **two other algorithms agree:** serial dictatorship (best rank picks first) and deferred acceptance with the proposal queue **reversed** give exactly the same seats;
  - **between rounds:** nobody who kept a seat ends worse; a frozen seat never changes; a slide stays in the institute; ranks equal the rule recomputed another way.
  - **0 failed checks.** **10 planted bugs** must each fail a check, and one **look-alike** (a change that seems wrong but can't change anything) must change nothing.
- **An independent check:** `xcheck.py` reads the dumped seat matrix, candidates and every round's answers, rebuilds the ranks, every round's lists and every round's seats by **serial dictatorship** in plain Python, and counts blocking pairs and downgrades (section 9).
- **What I changed after a run:**
  - **My first version broke the "nobody moves down" promise, and the checks caught it:** I cut each round's list from the candidate's **full** list. A candidate who chose **slide** in round 2 (same institute only) and **float** in round 3 got back the other institutes' programs that he had given up, and took a seat that a lower-ranked candidate was already holding: **9 downgrades, 3 of them frozen seats**. The fix is a rule, not a patch: **each round's list is cut from the previous round's list, so lists only shrink.** `xcheck.py` replays the old rule and finds the same 9.
  - **My first capacity and stability checks used the round's own capacity,** so the planted `WITHDRAW_SEAT_NOT_FREED` (a withdrawn seat never comes back) passed: the check agreed with the bug. They now use the real seat matrix, and it fails 4,374 times.
  - **My first stability check walked the list in the system's order,** so `CAT_BEFORE_OPEN` (category seat tried first) looked stable (8 failures, all downgrades). The check now walks the list in the **rule's** order: 758.
  - **Kept as found:** `SLIDE_ANY_INSTITUTE` (37) and `FREEZE_KEEPS_LIST` (219) are caught only by their own between-round checks; the seats they produce are stable, just not what the candidate asked for.

---

## 1. The problem
> **In one line:** give each of a few lakh candidates at most one seat from their own ordered list, so that nobody is refused a seat that went to someone with a worse rank, in several rounds, with category seats, and survive the day the results come out.
>
> **Picture:** a school sports day where children line up by their race times and, one by one, pick a team from their own wish list; anyone who could have joined a team ahead of a slower child would complain, so the order must be the race times, not who arrived first.

Real counselling (from memory): an entrance exam gives ranks; candidates fill choices over about 10 days; two mock allocations show what they would get; then about 6 rounds, each followed by seat acceptance and answers; seats left over are offered in special rounds.

## 2. Key definitions
- **Program:** one course at one institute (B.Tech CSE at institute 3). **Institute:** a college with several programs.
- **Seat matrix:** seats per program per **pool** (OPEN, OBC, SC, ST here).
- **Pool (virtual program):** (program, category). A category candidate can be placed in the OPEN pool **or** their category's pool.
- **Common rank / category rank:** the candidate's place among everyone / among their category, both from the same scores, so they agree in order.
- **Choice list:** the candidate's programs, best first; expanded here into pools: P-OPEN, then P-category.
- **Deferred acceptance (DA, Gale–Shapley):** free candidates propose to their next pool; a pool keeps its best candidates up to capacity and rejects the rest; rejected candidates go on down their list. Nothing is final until no one is rejected, hence "deferred".
- **Serial dictatorship:** candidates, in rank order, each take the best pool on their list that still has a seat. With one ranking used by every pool, it gives the same seats as DA.
- **Blocking pair:** a candidate and a pool where the candidate prefers that pool to their seat, **and** the pool has a free seat or holds someone with a worse rank. **Stable** = no blocking pairs: nobody can justly complain.
- **Freeze / float / slide / withdraw:** accept and stop; accept but want anything better; accept but want something better in the same institute only; give the seat up and leave.
- **Mock allocation:** a full run on the choices saved so far, shown to candidates but not binding.
- **Seat acceptance:** paying a fee and uploading documents within a deadline; not accepting = withdraw.

## 3. Step 1: requirements
**Functional:**
1. Register candidates with score, category and rank (from the exam body); load the seat matrix.
2. Choice filling: add, remove, reorder choices any number of times until the deadline; lock at the deadline; keep every version.
3. Mock allocations on day 3 and day 6 (my choice), shown in the portal.
4. Round k: run the allocation on locked lists and the seat matrix; publish each candidate's seat (or none); open seat acceptance for 3 days.
5. After acceptance: the candidate's answer (freeze, float, slide, or withdraw by not accepting); the next round uses the answers.
6. Explain any result: "you got P-OBC because P-OPEN's last rank was 1,412 and yours is 1,552".

**Non-functional:**
- **Correct and reproducible:** the same input gives the same output; publish the input hash and the output hash; anyone can rerun it.
- **Fair:** stable (no justified complaints); no first-come advantage anywhere in the allocation.
- **Survive deadlines and results day:** the last day of choice filling and 10:00 on results day are the peaks.
- **Auditable:** every list version, every run, every answer, kept for years (court cases happen).

**Out of scope:** the exam itself, document verification at the institute, fee refunds.

## 4. Step 2: estimates
```java
// Estimates for System Design Day 123 (all inputs are my assumptions, stated in the lesson)
public class SeatEst {
    public static void main(String[] a) {
        long cand = 200_000, seats = 62_000, avgChoices = 80, saves = 6;
        System.out.println("1. Choice filling (10 days)");
        long saveReq = cand * saves; double lastDay = saveReq * 0.30, peakHour = lastDay * 0.15;
        System.out.printf("  %,d candidates x %d saves = %,d saves; last day 30%% = %,.0f; busiest hour 15%% of that = %,.0f = %.0f saves/s (x5 for a burst: %.0f/s)%n",
                cand, saves, saveReq, lastDay, peakHour, peakHour / 3600, 5 * peakHour / 3600);
        long bytesPerList = avgChoices * 4 + 64;
        System.out.printf("  one list: %d choices x 4 bytes + 64 = %d bytes; all lists %.1f MB; every saved version kept: %.0f MB%n", avgChoices, bytesPerList, cand * bytesPerList / 1e6, saveReq * bytesPerList / 1e6);
        System.out.println("2. One allocation run");
        long virtual = avgChoices * 2, proposals = cand * virtual;
        System.out.printf("  at most %,d proposals (each candidate down a list of %d program-pools); at 50 ns each = %.1f s on one core%n", proposals, virtual, proposals * 50e-9);
        System.out.printf("  input %.0f MB, output %,d rows x 16 bytes = %.1f MB%n", cand * bytesPerList / 1e6, cand, cand * 16 / 1e6);
        System.out.println("3. Results day (round 1 published at 10:00)");
        double first10 = cand * 0.6, views = 3;
        System.out.printf("  60%% of %,d check in the first 10 minutes, 3 page views each: %,.0f views = %.0f/s average, %.0f/s at a 4x peak%n", cand, first10 * views, first10 * views / 600, 4 * first10 * views / 600);
        System.out.printf("  precomputed result pages: %,d x 2 KB = %.0f MB, small enough to push to every CDN edge before 10:00%n", cand, cand * 2048 / 1e6);
        System.out.println("4. Seat acceptance fee (3 days after each round)");
        double payers = seats * 0.9; System.out.printf("  about %,.0f payments in 72 h = %.2f/s average; if 20%% pay in the last hour: %.1f/s, %.0f/s at a 5x burst%n", payers, payers / (72 * 3600), payers * 0.2 / 3600, payers * 0.2 / 3600 * 5);
        System.out.println("5. Round sizes");
        System.out.printf("  candidates per seat: %.1f; seats per institute (120): %.0f%n", cand / (double) seats, seats / 120.0);
    }
}
```

Real output (JDK 21):

```text
1. Choice filling (10 days)
  200,000 candidates x 6 saves = 1,200,000 saves; last day 30% = 360,000; busiest hour 15% of that = 54,000 = 15 saves/s (x5 for a burst: 75/s)
  one list: 80 choices x 4 bytes + 64 = 384 bytes; all lists 76.8 MB; every saved version kept: 461 MB
2. One allocation run
  at most 32,000,000 proposals (each candidate down a list of 160 program-pools); at 50 ns each = 1.6 s on one core
  input 77 MB, output 200,000 rows x 16 bytes = 3.2 MB
3. Results day (round 1 published at 10:00)
  60% of 200,000 check in the first 10 minutes, 3 page views each: 360,000 views = 600/s average, 2400/s at a 4x peak
  precomputed result pages: 200,000 x 2 KB = 410 MB, small enough to push to every CDN edge before 10:00
4. Seat acceptance fee (3 days after each round)
  about 55,800 payments in 72 h = 0.22/s average; if 20% pay in the last hour: 3.1/s, 16/s at a 5x burst
5. Round sizes
  candidates per seat: 3.2; seats per institute (120): 517
```

What the numbers say:
- **Choice filling is small** in requests (15 saves a second in the busiest hour, 75 in a burst) but **big in importance**: the last-day rush must not lose a single save. A normal database with versioned rows handles it.
- **The allocation is tiny for a computer:** 32 million proposals at most, about 1.6 seconds on one core if each proposal costs 50 ns (an assumption, not measured). The hard parts are correctness, rules and audit, not speed.
- **Results day is the real load:** 600 views a second on average in the first 10 minutes, about 2,400 at the peak, all reading **one row each** that never changes after publication. Precompute every result page (410 MB) and serve it from a CDN; the database sees almost nothing.
- **Payments are spread** over 3 days: 16 a second at a burst; a payment gateway with idempotency keys handles it.

## 5. Step 3: the API
```
PUT  /candidates/{id}/choices        body: [programId, ...], If-Match: version   -> 200 {version}   (whole list, optimistic locking)
GET  /candidates/{id}/choices        -> {version, choices, lockedAt?}
GET  /candidates/{id}/mock/{n}       -> {pool, programId} or {none}
GET  /results/round/{k}/{id}         -> static JSON from the CDN: {round, seat, lastRanks}
POST /candidates/{id}/round/{k}/answer   body: {choice: FREEZE|FLOAT|SLIDE}, Idempotency-Key  -> 200
POST /candidates/{id}/round/{k}/fee      body: {paymentRef}, Idempotency-Key -> 200
POST /admin/rounds/{k}/run           -> {inputHash, outputHash, runId}   (one per round, re-runnable)
```
- **The whole list in one `PUT`,** with a version: no partial updates, no lost reorderings when two tabs are open.
- **Answers and fees are idempotent:** a double click or a retry must not create two answers.

## 6. Step 4: the data model
| Table | Key | Columns |
|---|---|---|
| `candidate` | id | score, category, common_rank, category_rank, status |
| `choice_list` | (candidate, version) | choices (array), saved_at, locked |
| `seat_matrix` | (round, program, pool) | seats |
| `allocation` | (round, candidate) | program, pool, input_hash |
| `answer` | (round, candidate) | choice, fee_paid, at |
| `run` | round | input_hash, output_hash, started, finished, code_version |

- **Lists are immutable versions:** a save inserts a new version; the locked version is the one used. Old versions are evidence.
- **The allocation is a pure function** of (locked lists, ranks, seat matrix, answers so far, code version): store the inputs' hash with every row.

## 7. Step 5: the high-level design
```
 candidates --> portal (web, mobile) --> choice service --> DB (versioned lists)
                                                   |
                         deadline --> lock + snapshot (one file per round, hashed)
                                                   |
                                 allocation job (one process, in memory, deterministic)
                                                   |
                         allocation table + result pages --> CDN --> candidates at 10:00
                                                   |
                         acceptance: payment gateway, documents, answers --> next round's snapshot
```
- **The allocation is a batch job, not a service:** read a snapshot, compute in memory, write results. One process is enough (section 4); run it twice on two machines and compare hashes before publishing.
- **Mock allocations reuse the same job** on unlocked snapshots.
- **Results are pushed, not computed on request:** generated as static pages before 10:00, then the CDN takes the load (System Design Day 27, ticket booking, uses a waiting room for the same kind of 10:00 rush in live sales).

## 8. Deep dive: the rules
1. **Ranks:** higher score first; ties by lower candidate id (my rule). Category rank = order among the same category.
2. **Pools per program:** OPEN gets what's left after the category shares (50 / 27 / 15 / 8%, rounded down).
3. **Expanded list:** for each program in the candidate's order: P-OPEN, then P-own-category (GEN candidates: OPEN only).
4. **Merit inside a pool:** OPEN by common rank, a category pool by category rank.
5. **Round 1:** deferred acceptance on the full expanded lists.
6. **Answers:** freeze (list becomes just the seat), float (the list up to and including the seat), slide (that, but only the same institute), withdraw (out; seat back to the matrix); no seat: keep the same list.
7. **Round k + 1:** deferred acceptance on the cut lists, **each cut from round k's list**, with the full seat matrix.
8. **Promise:** with these rules, everyone who kept a seat keeps it or moves up.

## 9. The simulation: a tiny world, the full world, ten planted bugs
```java
import java.io.*;
import java.util.*;

// System Design Day 123: centralised seat allocation in rounds. Ranks with a tie-break, category pools, candidate-proposing deferred acceptance,
// freeze / float / slide / withdraw between rounds, and checks recomputed from scratch. 10 planted bugs and 1 look-alike. "java SeatSim FILE" dumps the world.
public class SeatSim {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final String[] CAT = {"GEN", "OBC", "SC", "ST"};
    static final int[] SHARE = {50, 27, 15, 8};                       // % of each program's seats; pool 0 = OPEN
    // ---------- the world ----------
    static int N, P, INST;
    static int[] score, cat, id, rank, catRank, inst, progInst;      // per candidate / per program
    static int[][] cap;                                               // cap[p][pool]
    static int[][] choices;                                           // programs in preference order
    static void world(int n, int programs, long seed) {
        Random r = new Random(seed); N = n; P = programs; INST = programs / 4;
        score = new int[n]; cat = new int[n]; id = new int[n]; progInst = new int[programs]; cap = new int[programs][4]; choices = new int[n][];
        for (int p = 0; p < programs; p++) { progInst[p] = p / 4; int seats = 20 + r.nextInt(61), used = 0;
            for (int k = 1; k < 4; k++) { cap[p][k] = seats * SHARE[k] / 100; used += cap[p][k]; } cap[p][0] = seats - used; }
        double[] pop = new double[programs]; for (int p = 0; p < programs; p++) pop[p] = Math.pow(0.97, progInst[p]) * (0.6 + 0.8 * r.nextDouble());   // older institutes more popular
        List<Integer> order = new ArrayList<>(); for (int c = 0; c < n; c++) order.add(c); Collections.shuffle(order, r);   // input order != id order
        for (int c = 0; c < n; c++) {
            id[c] = order.get(c); score[c] = r.nextInt(3000); int u = r.nextInt(100); cat[c] = u < 50 ? 0 : u < 80 ? 1 : u < 93 ? 2 : 3;
            int k = 1 + r.nextInt(40); LinkedHashSet<Integer> s = new LinkedHashSet<>();
            while (s.size() < k) { double best = -1; int bp = 0; for (int t = 0; t < 3; t++) { int p = r.nextInt(programs); double w = pop[p] * (0.5 + r.nextDouble()); if (w > best) { best = w; bp = p; } } s.add(bp); }
            choices[c] = s.stream().mapToInt(Integer::intValue).toArray();
        }
        rank = new int[n]; catRank = new int[n];
        Integer[] byMerit = new Integer[n]; for (int c = 0; c < n; c++) byMerit[c] = c;
        Arrays.sort(byMerit, bug("TIE_BREAK_BY_INPUT_ORDER") ? (a, b) -> score[b] - score[a] : (a, b) -> score[b] != score[a] ? score[b] - score[a] : id[a] - id[b]);
        int[] next = new int[4];
        for (int i = 0; i < n; i++) { int c = byMerit[i]; rank[c] = i + 1; catRank[c] = ++next[cat[c]]; }
    }
    // a "virtual program" (p, pool) is encoded as p * 4 + pool
    static int[] expanded(int c) {                                    // OPEN first, then the candidate's category pool
        int[] e = new int[choices[c].length * 2]; int k = 0;
        for (int p : choices[c]) {
            boolean catOk = cat[c] != 0 || bug("GEN_IN_CATEGORY_POOL");
            int poolCat = cat[c] != 0 ? cat[c] : 1;
            if (bug("CAT_BEFORE_OPEN") && catOk) { e[k++] = p * 4 + poolCat; e[k++] = p * 4; }
            else { e[k++] = p * 4; if (catOk) e[k++] = p * 4 + poolCat; }
        }
        return Arrays.copyOf(e, k);
    }
    static int merit(int c, int v) { return v % 4 == 0 || bug("LOOKALIKE_POOL_BY_COMMON_RANK") ? rank[c] : catRank[c]; }   // smaller = better
    // ---------- deferred acceptance ----------
    static int[] da(int[][] lists, int[][] capacity, boolean reverseQueue) {   // lists[c] = virtual programs in order (null = not taking part)
        int V = P * 4; int[] held = new int[N]; Arrays.fill(held, -1); int[] nextIdx = new int[N];
        List<PriorityQueue<Integer>> pools = new ArrayList<>();
        for (int v = 0; v < V; v++) { final int vv = v; pools.add(new PriorityQueue<>((a, b) -> merit(b, vv) - merit(a, vv))); }   // head = worst held
        ArrayDeque<Integer> free = new ArrayDeque<>();
        for (int c = 0; c < N; c++) if (lists[c] != null) { if (reverseQueue) free.addFirst(c); else free.addLast(c); }
        while (!free.isEmpty()) {
            int c = free.pollFirst();
            if (nextIdx[c] >= lists[c].length) continue;              // list exhausted: unassigned
            int v = lists[c][nextIdx[c]++]; int capV = capacity[v / 4][v % 4] + (bug("CAPACITY_OFF_BY_ONE") ? 1 : 0);
            PriorityQueue<Integer> q = pools.get(v);
            if (capV <= 0) { free.addFirst(c); continue; }
            q.add(c); held[c] = v;
            if (q.size() > capV) {
                int out;
                if (bug("REJECT_BEST_NOT_WORST")) { out = q.stream().min(Comparator.comparingInt(x -> merit(x, v))).get(); q.remove(out); } else out = q.poll();
                held[out] = -1; if (!bug("STOP_AT_FIRST_REJECT")) free.addFirst(out);
            }
        }
        return held;
    }
    static int[] serial(int[][] lists, int[][] capacity) {           // a second algorithm: candidates in rank order take their best seat left
        Integer[] o = new Integer[N]; for (int c = 0; c < N; c++) o[c] = c; Arrays.sort(o, Comparator.comparingInt(c -> rank[c]));
        int[][] left = new int[P][4]; for (int p = 0; p < P; p++) left[p] = capacity[p].clone();
        int[] got = new int[N]; Arrays.fill(got, -1);
        for (int c : o) if (lists[c] != null) for (int v : lists[c]) if (left[v / 4][v % 4] > 0) { left[v / 4][v % 4]--; got[c] = v; break; }
        return got;
    }
    // ---------- rounds ----------
    static final int FREEZE = 0, FLOAT = 1, SLIDE = 2, WITHDRAW = 3, NONE = -1;
    static int[] lastChoice;                                          // what each candidate chose after the last round
    static int[][] roundLists(int[][] prevLists, int[] held, int[] choice) {   // each list is cut from the previous round's list: lists only shrink
        int[][] l = new int[N][];
        for (int c = 0; c < N; c++) {
            if (prevLists[c] == null || choice[c] == WITHDRAW) continue;
            if (held[c] < 0) { l[c] = prevLists[c]; continue; }          // still waiting: the same list
            int[] f = prevLists[c]; int at = 0; while (f[at] != held[c]) at++;
            int end = bug("HELD_SEAT_NOT_GUARANTEED") ? at : at + 1;
            int mode = choice[c] == FREEZE && bug("FREEZE_KEEPS_LIST") ? FLOAT : choice[c] == SLIDE && bug("SLIDE_ANY_INSTITUTE") ? FLOAT : choice[c];
            List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < end; i++) {
                if (mode == FREEZE && f[i] != held[c]) continue;
                if (mode == SLIDE && progInst[f[i] / 4] != progInst[held[c] / 4]) continue;
                keep.add(f[i]);
            }
            l[c] = keep.stream().mapToInt(Integer::intValue).toArray();
        }
        return l;
    }
    static int[][] capacityAfter(int[] held, int[] choice) {          // the seat matrix doesn't shrink: withdrawn seats come back
        int[][] c = new int[P][4]; for (int p = 0; p < P; p++) c[p] = cap[p].clone();
        if (bug("WITHDRAW_SEAT_NOT_FREED")) for (int x = 0; x < N; x++) if (choice[x] == WITHDRAW && held[x] >= 0) c[held[x] / 4][held[x] % 4]--;
        return c;
    }
    // ---------- checks (recomputed from scratch) ----------
    static long[] fails = new long[10];                                // capacity, eligibility, stability, serial, order, downgrade, freeze, slide, ranks, held-in-list
    static void check(int[][] lists, int[][] capacity, int[] held, int[] prevHeld, int[] prevChoice) {
        int[][] count = new int[P][4];
        for (int c = 0; c < N; c++) if (held[c] >= 0) { count[held[c] / 4][held[c] % 4]++;
            if (held[c] % 4 != 0 && held[c] % 4 != cat[c]) fails[1]++;
            boolean in = false; if (lists[c] != null) for (int v : lists[c]) in |= v == held[c]; if (!in) fails[9]++; }
        for (int p = 0; p < P; p++) for (int k = 0; k < 4; k++) if (count[p][k] > cap[p][k]) fails[0]++;   // the real seat matrix, not the round's input
        int[][] worst = new int[P * 4][]; // worst held merit per virtual program
        for (int v = 0; v < P * 4; v++) worst[v] = new int[]{-1};
        for (int c = 0; c < N; c++) if (held[c] >= 0) { int v = held[c], m = specMerit(c, v); if (m > worst[v][0]) worst[v][0] = m; }
        for (int c = 0; c < N; c++) if (lists[c] != null) for (int v : specOrder(c, lists[c])) {       // every virtual program c prefers to its seat
            if (v == held[c]) break;
            if (v % 4 != 0 && v % 4 != cat[c]) continue;
            boolean room = count[v / 4][v % 4] < cap[v / 4][v % 4], beats = worst[v][0] > specMerit(c, v);
            if (room || beats) { fails[2]++; break; }
        }
        if (!Arrays.equals(held, serial(lists, capacity))) fails[3]++;
        if (!Arrays.equals(held, da(lists, capacity, true))) fails[4]++;
        if (prevHeld != null) for (int c = 0; c < N; c++) if (prevHeld[c] >= 0 && prevChoice[c] != WITHDRAW) {
            int[] f = specOrder(c, fullList(c)); int was = indexOf(f, prevHeld[c]), now = held[c] < 0 ? Integer.MAX_VALUE : indexOf(f, held[c]);
            if (now > was) fails[5]++;
            if (prevChoice[c] == FREEZE && held[c] != prevHeld[c]) fails[6]++;
            if (prevChoice[c] == SLIDE && held[c] >= 0 && progInst[held[c] / 4] != progInst[prevHeld[c] / 4]) fails[7]++;
        }
    }
    static int specMerit(int c, int v) { return v % 4 == 0 ? rank[c] : catRank[c]; }
    static int[] fullList(int c) { int[] e = new int[choices[c].length * 2]; int k = 0; for (int p : choices[c]) { e[k++] = p * 4; if (cat[c] != 0) e[k++] = p * 4 + cat[c]; } return Arrays.copyOf(e, k); }
    static int[] specOrder(int c, int[] l) {                          // the list in the rule's order (OPEN before the category pool), whatever the system did
        int[] f = fullList(c); return Arrays.stream(l).boxed().filter(v -> indexOf(f, v) < Integer.MAX_VALUE - 1).sorted(Comparator.comparingInt(v -> indexOf(f, v))).mapToInt(Integer::intValue).toArray(); }
    static int indexOf(int[] a, int x) { for (int i = 0; i < a.length; i++) if (a[i] == x) return i; return Integer.MAX_VALUE - 1; }
    static void checkRanks() {                                         // ranks from the rule, computed a different way: count who beats you
        int[] ord = new int[N]; Integer[] o = new Integer[N]; for (int c = 0; c < N; c++) o[c] = c;
        Arrays.sort(o, (a, b) -> Long.compare((long) (3000 - score[a]) * 10_000_000 + id[a], (long) (3000 - score[b]) * 10_000_000 + id[b]));
        int[] nc = new int[4]; for (int i = 0; i < N; i++) { if (rank[o[i]] != i + 1) fails[8]++; if (catRank[o[i]] != ++nc[cat[o[i]]]) fails[8]++; }
    }
    static String name(int v) { return v < 0 ? "none" : "P" + (v / 4) + "(I" + progInst[v / 4] + ")-" + (v % 4 == 0 ? "OPEN" : CAT[v % 4]); }

    static int[][] lastLists;
    static final String[] SHORT = {"capacity", "eligibility", "stability", "serial", "order", "downgrade", "freeze", "slide", "ranks", "on-list"};
    static int[][] run(boolean print, PrintWriter dump) {             // 3 rounds; returns held per round
        Random r = new Random(99); Arrays.fill(fails, 0); checkRanks();
        int[][] full = new int[N][]; for (int c = 0; c < N; c++) full[c] = expanded(c);
        int[] choice = new int[N]; Arrays.fill(choice, NONE); int[] prev = null, prevChoice = null; int[][] out = new int[3][];
        for (int round = 1; round <= 3; round++) {
            int[][] lists = round == 1 ? full : roundLists(lastLists, prev, choice);
            lastLists = lists;
            int[][] capacity = round == 1 ? cap : capacityAfter(prev, choice);
            int[] held = da(lists, capacity, false);
            check(lists, capacity, held, prev, prevChoice);
            out[round - 1] = held;
            int assigned = 0, moved = 0, active = 0; for (int c = 0; c < N; c++) { if (lists[c] != null) active++; if (held[c] >= 0) assigned++; if (prev != null && prev[c] >= 0 && held[c] != prev[c] && held[c] >= 0) moved++; }
            int[] nextChoice = new int[N]; Arrays.fill(nextChoice, NONE); int[] cnt = new int[4];
            for (int c = 0; c < N; c++) {
                if (lists[c] == null) { nextChoice[c] = WITHDRAW; continue; }
                if (held[c] < 0) continue;
                boolean top = held[c] == full[c][0];
                int u = r.nextInt(100); int ch = choice[c] == FREEZE ? FREEZE : top ? FREEZE : u < 40 ? FREEZE : u < 75 ? FLOAT : u < 85 ? SLIDE : WITHDRAW;
                nextChoice[c] = ch; cnt[ch]++;
            }
            if (print) System.out.printf("  round %d: %,d taking part, %,d seats held (%,d moved up since last round); then %,d freeze, %,d float, %,d slide, %,d withdraw%n",
                    round, active, assigned, moved, cnt[0], cnt[1], cnt[2], cnt[3]);
            if (dump != null) for (int c = 0; c < N; c++) dump.println("R " + round + " " + c + " " + held[c] + " " + nextChoice[c]);
            prev = held; prevChoice = nextChoice; choice = nextChoice;
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. A tiny world, traced ==");
        demo();
        System.out.println("\n== 2. The full world: 20,000 candidates, 120 programs in 30 institutes, 3 rounds ==");
        world(20_000, 120, 2026);
        int seats = 0; for (int[] c : cap) for (int x : c) seats += x;
        long listLen = 0; for (int[] ch : choices) listLen += ch.length;
        int ties = 0; Map<Integer, Integer> sc = new HashMap<>(); for (int s : score) sc.merge(s, 1, Integer::sum); for (int v : sc.values()) if (v > 1) ties += v;
        System.out.printf("seats %,d (OPEN %,d); choices %,d (%.1f per candidate); candidates sharing a score with someone: %,d%n", seats, Arrays.stream(cap).mapToInt(c -> c[0]).sum(), listLen, listLen / (double) N, ties);
        PrintWriter dump = args.length > 0 ? new PrintWriter(args[0]) : null;
        if (dump != null) { dump.println("W " + N + " " + P); for (int p = 0; p < P; p++) dump.println("S " + p + " " + progInst[p] + " " + cap[p][0] + " " + cap[p][1] + " " + cap[p][2] + " " + cap[p][3]);
            for (int c = 0; c < N; c++) { StringBuilder b = new StringBuilder("C " + c + " " + id[c] + " " + score[c] + " " + cat[c]); for (int p : choices[c]) b.append(' ').append(p); dump.println(b); } }
        int[][] res = run(true, dump);
        if (dump != null) dump.close();
        int[] last = res[2]; int[] byPool = new int[4]; int top1 = 0, got = 0;
        for (int c = 0; c < N; c++) if (last[c] >= 0) { byPool[last[c] % 4]++; got++; if (last[c] / 4 == choices[c][0]) top1++; }
        int catInOpen = 0; for (int c = 0; c < N; c++) if (last[c] >= 0 && cat[c] != 0 && last[c] % 4 == 0) catInOpen++;
        System.out.printf("after round 3: %,d seats held (OPEN %,d, OBC %,d, SC %,d, ST %,d); %,d category candidates hold OPEN seats on merit; %,d got their first choice%n", got, byPool[0], byPool[1], byPool[2], byPool[3], catInOpen, top1);
        int empty = 0; for (int p = 0; p < P; p++) for (int k = 0; k < 4; k++) { int used = 0; for (int c = 0; c < N; c++) if (last[c] == p * 4 + k) used++; empty += cap[p][k] - used; }
        System.out.printf("empty seats after round 3: %,d (nobody left who listed them, or withdrawals in round 3)%n", empty);
        String[] names = {"capacity", "eligibility", "stability (blocking pairs)", "DA = serial dictatorship", "DA = DA with reversed proposal order", "no downgrade", "freeze keeps the seat", "slide stays in the institute", "ranks = the rule", "seat is on the candidate's list"};
        long tot = 0; StringBuilder sb = new StringBuilder(); for (int i = 0; i < 10; i++) { tot += fails[i]; sb.append(String.format("%n  %-37s %d", names[i], fails[i])); }
        System.out.println("failed checks:" + sb + "\n  total " + tot);

        System.out.println("\n== 3. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"CAT_BEFORE_OPEN", "CAPACITY_OFF_BY_ONE", "REJECT_BEST_NOT_WORST", "STOP_AT_FIRST_REJECT", "GEN_IN_CATEGORY_POOL", "TIE_BREAK_BY_INPUT_ORDER",
                         "HELD_SEAT_NOT_GUARANTEED", "FREEZE_KEEPS_LIST", "SLIDE_ANY_INSTITUTE", "WITHDRAW_SEAT_NOT_FREED"};
        int caught = 0;
        for (String b : bugs) { BUG = b; world(4_000, 40, 7); run(false, null); BUG = ""; long t = Arrays.stream(fails).sum(); if (t > 0) caught++;
            StringBuilder w = new StringBuilder(); for (int i = 0; i < 10; i++) if (fails[i] > 0) w.append(SHORT[i]).append(' ').append(fails[i]).append(", ");
            System.out.printf("  %-25s %,6d failed checks (%s)%n", b, t, w.length() > 0 ? w.substring(0, w.length() - 2) : "NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);
        world(4_000, 40, 7); int[][] a = run(false, null); BUG = "LOOKALIKE_POOL_BY_COMMON_RANK"; world(4_000, 40, 7); int[][] b2 = run(false, null); BUG = "";
        System.out.println("look-alike: category pools ranked by the common rank instead of the category rank: rounds equal " + (Arrays.deepEquals(a, b2) ? "3 of 3" : "NOT all")
                + " (the category rank is the common rank's order restricted to the category, so every comparison inside a pool agrees)");
    }
    static void demo() {
        // 6 candidates, 2 programs in 1 institute, 1 OPEN + 1 OBC seat each
        N = 6; P = 2; INST = 1; progInst = new int[]{0, 0}; cap = new int[][]{{1, 1, 0, 0}, {1, 1, 0, 0}};
        score = new int[]{90, 85, 85, 80, 70, 60}; cat = new int[]{0, 1, 0, 1, 1, 0}; id = new int[]{1, 2, 3, 4, 5, 6};
        choices = new int[][]{{0, 1}, {0, 1}, {0}, {0, 1}, {1}, {1, 0}};
        rank = new int[N]; catRank = new int[N]; int[] nc = new int[4];
        Integer[] o = {0, 1, 2, 3, 4, 5}; Arrays.sort(o, (x, y) -> score[y] != score[x] ? score[y] - score[x] : id[x] - id[y]);
        for (int i = 0; i < N; i++) { rank[o[i]] = i + 1; catRank[o[i]] = ++nc[cat[o[i]]]; }
        for (int c = 0; c < N; c++) { StringBuilder s = new StringBuilder(); for (int v : expanded(c)) s.append(name(v)).append(' ');
            System.out.printf("  C%d %s score %d rank %d (category rank %d): %s%n", id[c], CAT[cat[c]], score[c], rank[c], catRank[c], s.toString().trim()); }
        int[][] full = new int[N][]; for (int c = 0; c < N; c++) full[c] = expanded(c);
        int[] h = da(full, cap, false);
        for (int c = 0; c < N; c++) System.out.printf("  round 1: C%d -> %s%n", id[c], name(h[c]));
        int[] choice = {FREEZE, FLOAT, NONE, NONE, WITHDRAW, NONE};   // C1 freezes, C2 floats (wants P0-OPEN), C5 withdraws
        System.out.println("  then C1 freezes, C2 floats, C5 withdraws (its P1-OBC seat comes back)");
        int[] h2 = da(roundLists(full, h, choice), capacityAfter(h, choice), false);
        for (int c = 0; c < N; c++) System.out.printf("  round 2: C%d -> %s%s%n", id[c], name(h2[c]), h2[c] != h[c] ? "   (changed)" : "");
    }
}
```

Real output (JDK 21):

```text
== 1. A tiny world, traced ==
  C1 GEN score 90 rank 1 (category rank 1): P0(I0)-OPEN P1(I0)-OPEN
  C2 OBC score 85 rank 2 (category rank 1): P0(I0)-OPEN P0(I0)-OBC P1(I0)-OPEN P1(I0)-OBC
  C3 GEN score 85 rank 3 (category rank 2): P0(I0)-OPEN
  C4 OBC score 80 rank 4 (category rank 2): P0(I0)-OPEN P0(I0)-OBC P1(I0)-OPEN P1(I0)-OBC
  C5 OBC score 70 rank 5 (category rank 3): P1(I0)-OPEN P1(I0)-OBC
  C6 GEN score 60 rank 6 (category rank 3): P1(I0)-OPEN P0(I0)-OPEN
  round 1: C1 -> P0(I0)-OPEN
  round 1: C2 -> P0(I0)-OBC
  round 1: C3 -> none
  round 1: C4 -> P1(I0)-OPEN
  round 1: C5 -> P1(I0)-OBC
  round 1: C6 -> none
  then C1 freezes, C2 floats, C5 withdraws (its P1-OBC seat comes back)
  round 2: C1 -> P0(I0)-OPEN
  round 2: C2 -> P0(I0)-OBC
  round 2: C3 -> none
  round 2: C4 -> P1(I0)-OPEN
  round 2: C5 -> none   (changed)
  round 2: C6 -> none

== 2. The full world: 20,000 candidates, 120 programs in 30 institutes, 3 rounds ==
seats 5,673 (OPEN 3,019); choices 409,559 (20.5 per candidate); candidates sharing a score with someone: 19,975
  round 1: 20,000 taking part, 5,673 seats held (0 moved up since last round); then 3,515 freeze, 1,281 float, 354 slide, 523 withdraw
  round 2: 19,477 taking part, 5,673 seats held (315 moved up since last round); then 4,374 freeze, 752 float, 215 slide, 332 withdraw
  round 3: 19,145 taking part, 5,673 seats held (173 moved up since last round); then 4,892 freeze, 444 float, 139 slide, 198 withdraw
after round 3: 5,673 seats held (OPEN 3,019, OBC 1,467, SC 789, ST 398); 1,076 category candidates hold OPEN seats on merit; 3,453 got their first choice
empty seats after round 3: 0 (nobody left who listed them, or withdrawals in round 3)
failed checks:
  capacity                              0
  eligibility                           0
  stability (blocking pairs)            0
  DA = serial dictatorship              0
  DA = DA with reversed proposal order  0
  no downgrade                          0
  freeze keeps the seat                 0
  slide stays in the institute          0
  ranks = the rule                      0
  seat is on the candidate's list       0
  total 0

== 3. Planted bugs (each must make a check fail) ==
  CAT_BEFORE_OPEN              758 failed checks (stability 750, downgrade 8)
  CAPACITY_OFF_BY_ONE          480 failed checks (capacity 477, serial 3)
  REJECT_BEST_NOT_WORST      7,963 failed checks (stability 7960, serial 3)
  STOP_AT_FIRST_REJECT       7,575 failed checks (stability 7572, serial 3)
  GEN_IN_CATEGORY_POOL         412 failed checks (eligibility 271, stability 111, serial 3, order 1, downgrade 26)
  TIE_BREAK_BY_INPUT_ORDER   2,635 failed checks (ranks 2635)
  HELD_SEAT_NOT_GUARANTEED   4,807 failed checks (downgrade 2474, freeze 2333)
  FREEZE_KEEPS_LIST            219 failed checks (freeze 219)
  SLIDE_ANY_INSTITUTE           37 failed checks (slide 37)
  WITHDRAW_SEAT_NOT_FREED    4,374 failed checks (stability 4374)
caught 10 of 10
look-alike: category pools ranked by the common rank instead of the category rank: rounds equal 3 of 3 (the category rank is the common rank's order restricted to the category, so every comparison inside a pool agrees)
```

**The tiny world:** C2 (OBC, rank 2) wants P0 first; P0-OPEN goes to C1 (rank 1), so C2 gets **P0-OBC**; C3 (GEN, rank 3) wanted only P0 and gets nothing, though his rank is better than C4's, because the only seat left in P0 is OBC and he isn't eligible. C4 (OBC) loses P0-OBC to C2 and takes **P1-OPEN** on merit. C6 (GEN, rank 6) loses P1-OPEN to C4 and P0-OPEN to C1: nothing. In round 2, C5 withdraws, so P1-OBC comes back, but it stays empty: C6 and C3 are GEN, and the only other OBC candidates (C2, C4) hold seats they list **above** P1-OBC (a candidate who gives no answer keeps the list up to the seat, like float, in the lab). C2's float can't help either, because P0-OPEN is frozen by C1. An empty seat after a withdrawal is normal: it is offered again only to candidates who want it.

**The full world:** 315 candidates move up in round 2 and 173 in round 3 as seats come back; 1,076 category candidates hold **OPEN** seats on merit (OPEN is not a "general" quota); every check is 0.

**The independent Python check** (run on the dump of the same world):

```python
# Independent check for System Design Day 123: rebuild the ranks, every round's lists and every round's seats from the dump with plain Python,
# using serial dictatorship (best rank picks first) instead of deferred acceptance, then count blocking pairs and downgrades
import sys
cap, inst, C = {}, {}, {}
R = {}
for line in open(sys.argv[1]):
    t = line.split()
    if t[0] == 'S': p = int(t[1]); inst[p] = int(t[2]); cap[p] = list(map(int, t[3:7]))
    elif t[0] == 'C': C[int(t[1])] = dict(id=int(t[2]), score=int(t[3]), cat=int(t[4]), ch=list(map(int, t[5:])))
    elif t[0] == 'R': R.setdefault(int(t[1]), {})[int(t[2])] = (int(t[3]), int(t[4]))
order = sorted(C, key=lambda c: (-C[c]['score'], C[c]['id']))          # the rule: higher score first, then lower id
rank = {c: i + 1 for i, c in enumerate(order)}
seen = {}; crank = {}
for c in order: k = C[c]['cat']; seen[k] = seen.get(k, 0) + 1; crank[c] = seen[k]
def full(c):
    out = []
    for p in C[c]['ch']:
        out.append((p, 0))
        if C[c]['cat']: out.append((p, C[c]['cat']))
    return out
lists = {c: full(c) for c in C}
bad = blocking = down = 0; prev = None
for rnd in (1, 2, 3):
    if rnd > 1:
        new = {}
        for c, l in lists.items():
            h, choice = prev[c]
            if choice == 3: continue                                     # withdrew
            if h is None: new[c] = l; continue
            cut = l[:l.index(h) + 1]
            if choice == 0: cut = [h]
            elif choice == 2: cut = [v for v in cut if inst[v[0]] == inst[h[0]]]
            new[c] = cut
        lists = new
    left = {p: cap[p][:] for p in cap}; got = {}
    for c in order:
        got[c] = None
        for (p, k) in lists.get(c, []):
            if left[p][k] > 0: left[p][k] -= 1; got[c] = (p, k); break
    for c in C:
        jh = R[rnd][c][0]; jv = None if jh < 0 else (jh // 4, jh % 4)
        if jv != got[c]: bad += 1
    worst = {}
    for c, v in got.items():
        if v: m = rank[c] if v[1] == 0 else crank[c]; worst[v] = max(worst.get(v, 0), m)
    used = {}
    for v in got.values():
        if v: used[v] = used.get(v, 0) + 1
    for c, l in lists.items():
        for v in l:
            if v == got[c]: break
            m = rank[c] if v[1] == 0 else crank[c]
            if used.get(v, 0) < cap[v[0]][v[1]] or worst.get(v, 0) > m: blocking += 1; break
    if prev:
        for c in C:
            h, ch = prev[c]
            if h and ch != 3:
                f = full(c); now = got.get(c)
                if now is None or f.index(now) > f.index(h): down += 1
    prev = {c: (got[c], R[rnd][c][1]) for c in C}
print(f'{len(C):,} candidates, {len(cap)} programs, 3 rounds re-run by serial dictatorship: {bad} seats differ from the Java, {blocking} blocking pairs, {down} downgrades')
# can it fail? the first version of my own Java rule: lists re-cut from the FULL list every round
lists = {c: full(c) for c in C}; prev = None; down2 = 0
for rnd in (1, 2, 3):
    if rnd > 1:
        new = {}
        for c in C:
            h, choice = prev[c]
            if choice == 3 or c not in prevlists: continue
            l = full(c)
            if h is None: new[c] = l; continue
            cut = l[:l.index(h) + 1]
            if choice == 0: cut = [h]
            elif choice == 2: cut = [v for v in cut if inst[v[0]] == inst[h[0]]]
            new[c] = cut
        lists = new
    prevlists = lists
    left = {p: cap[p][:] for p in cap}; got = {}
    for c in order:
        got[c] = None
        for (p, k) in lists.get(c, []):
            if left[p][k] > 0: left[p][k] -= 1; got[c] = (p, k); break
    if prev:
        for c in C:
            h, ch = prev[c]
            if h and ch != 3 and c in lists:
                f = full(c); now = got[c]
                if now is None or f.index(now) > f.index(h): down2 += 1
    prev = {c: (got[c], R[rnd][c][1]) for c in C}
print(f'to show it can fail: re-cutting from the full list each round (a slider who later floats gets other institutes back) gives {down2} downgrades')
```

Real output:

```text
20,000 candidates, 120 programs, 3 rounds re-run by serial dictatorship: 0 seats differ from the Java, 0 blocking pairs, 0 downgrades
to show it can fail: re-cutting from the full list each round (a slider who later floats gets other institutes back) gives 9 downgrades
```

## 10. Deep dive: why deferred acceptance (and why it equals picking in rank order)
- **First come, first served is unfair and fragile:** whoever's request arrives first wins, so the system becomes a race (bots, refresh storms), and a better-ranked candidate can lose to a worse one. DA has no arrival order at all: the lab's reversed queue gives identical seats.
- **Stability is the fairness promise:** after DA, no candidate can point at a seat they wanted that went to someone ranked below them for that pool (0 blocking pairs in every round).
- **Candidate-optimal:** among all stable outcomes, candidate-proposing DA gives every candidate their best one (from memory, Gale and Shapley 1962; Roth's work on school choice). Listing your true order is the best strategy: there is no point in "playing safe" by hiding a dream choice.
- **With one ranking, DA = serial dictatorship:** every pool ranks candidates in the same order (the category rank is the common rank's order restricted to the category), so the best-ranked candidate gets their first available choice, then the next, and so on. The lab checks this every round (0 differences) and `xcheck.py` uses only serial dictatorship.
- **The look-alike:** ranking a category pool by the **common** rank instead of the category rank changes nothing (3 of 3 rounds equal): inside a pool only the order matters, and the two orders agree.

## 11. Deep dive: category seats, the order OPEN then category
- **Try OPEN first:** a category candidate whose rank earns an OPEN seat takes it, leaving the category seat for the next category candidate. Trying the category seat first (`CAT_BEFORE_OPEN`) uses up category seats on candidates who didn't need them: 750 blocking pairs (a category candidate holds P-OBC while P-OPEN would have taken them).
- **Eligibility is a hard rule:** GEN candidates never enter category pools (`GEN_IN_CATEGORY_POOL`: 271 eligibility failures).
- **Unfilled category seats** stay empty in these rules; real counselling converts them to OPEN in a late round (from memory); that is a seat-matrix change between rounds, which the same design supports.

## 12. Deep dive: rounds, answers and the promise
- **Freeze** removes everything but the seat; **float** keeps everything above it; **slide** keeps only the same institute above it. All three keep the held seat as the **last** entry, which is what guarantees it: nobody above in rank can want it (they had their chance in the previous round), so the candidate can only move up. Without the held seat (`HELD_SEAT_NOT_GUARANTEED`): 2,474 downgrades and 2,333 frozen candidates thrown out.
- **Lists may only shrink:** the guarantee needs every candidate ranked above you to be unable to want your seat in the next round. If a list can grow (a slider turning floater gets other institutes back), that breaks: my first version, 9 downgrades. So: a choice given up is gone for good. (From memory, the real counselling also lets candidates move only from float to slide to freeze, never back.)
- **Withdrawn seats come back** to the matrix for the next round (`WITHDRAW_SEAT_NOT_FREED` leaves them empty while candidates who want them wait: 4,374 blocking pairs).
- **Moves cascade:** one withdrawal can move several people up a chain (315 moves in round 2 from 523 withdrawals plus floaters' improvements).

## 13. Failures
- **The allocation job crashes:** it is a pure function of a snapshot; rerun it. Nothing is published until two runs agree on the output hash.
- **A bug in the rules is found after publication:** keep the run's code version and input hash; rerun with the fix and publish a corrected round with an explanation (and a rule that nobody loses an accepted seat; from memory, courts expect that).
- **The portal goes down on the last day of choice filling:** extend the deadline (the schedule is a configuration, not code); never "lock whatever we have" silently.
- **Payment gateway confirms late:** accept by the gateway's timestamp, not by arrival; reconcile before the next round's snapshot.
- **Results day overload:** static pages on a CDN; if the CDN fails, a queue page (waiting room) in front of a read-only replica.

## 14. Java built-ins used today, explained
- **`PriorityQueue` with a reversed comparator:** each pool keeps its worst holder at the head, so rejecting the worst is `poll()`: O(log capacity).
- **`ArrayDeque` as the free list:** O(1) at both ends; the lab adds to the other end to show the order doesn't matter.
- **`Arrays.sort(Integer[], comparator)`:** a stable merge sort (TimSort, Backend Day 100) for the rank order.
- **`LinkedHashSet`:** unique choices in insertion order when generating lists.
- **`Collections.shuffle(list, random)`:** makes input order differ from id order so the tie-break bug can show.
- **`Arrays.equals` / `Arrays.deepEquals`:** compare whole allocations between algorithms and runs.

## 15. Common mistakes
1. **First come, first served:** turns allocation into a race and breaks fairness.
2. **Trying category seats before OPEN:** wastes reserved seats.
3. **Dropping the held seat from a floater's list:** people lose seats they accepted.
4. **Letting lists grow between rounds:** breaks the no-downgrade promise.
5. **Not returning withdrawn seats:** empty seats while people wait.
6. **A tie-break that depends on input order or the database's row order:** results change between reruns.
7. **Checking the system with its own inputs:** a check that uses the round's own capacity agreed with a capacity bug.
8. **Computing results on request at 10:00:** precompute and push to a CDN.
9. **Updating choice lists in place:** keep versions; they are evidence.
10. **No published hash:** nobody can verify that the published run is the run you made.

## 16. Every-corner checklist
- Ties in score: the tie-break rule, independent of input order.
- A category candidate who earns OPEN: takes OPEN.
- A pool with 0 seats (small programs: 8% of 20 is 1; of 12 would be 0).
- A candidate with one choice; a candidate whose list is exhausted: no seat, not an error.
- Freeze, float, slide, withdraw, and no answer (treated as withdraw).
- A slider who wants to float later: not allowed (lists only shrink).
- A withdrawal that frees a seat nobody remaining wants: stays empty.
- Reruns: same input → same output, any proposal order.
- Results page for a candidate with no seat ("not allotted in round 2; you remain in the next round").

## 17. Interview questions with answers
1. **Why not first come, first served?** It rewards speed, not rank; DA makes arrival order irrelevant and the result stable.
2. **What is a stable matching?** No candidate–pool pair where the candidate prefers the pool and the pool has room or holds someone worse.
3. **How does deferred acceptance work?** Candidates propose down their lists; pools keep the best so far up to capacity and reject the rest; repeat until nobody is rejected.
4. **Why does it equal serial dictatorship here?** Every pool ranks by the same exam order, so the best-ranked candidate is never rejected and gets their first available choice, and so on down.
5. **Can a candidate gain by lying about their order?** No, not with candidate-proposing DA (from memory, it is strategy-proof for the proposing side).
6. **How are category seats handled?** Separate pools per program; a category candidate is tried for OPEN first, then the category pool.
7. **How do rounds guarantee nobody moves down?** The held seat stays last on the list and lists only shrink, so nobody above can take it.
8. **How big is the computation?** At most a few tens of millions of proposals: seconds. The design effort is in rules, audit and results day.
9. **How do you handle results day?** Precompute static pages, push to a CDN, publish at a fixed time; the database is not on the read path.
10. **How do you make the run trustworthy?** Snapshot + hash of inputs, deterministic code with a version, two independent runs compared, outputs hashed and kept.

## 18. Scenario-based questions
1. **"A candidate says someone with a worse rank got the seat he listed above his own."** Check the pools: the other candidate may hold a category seat he isn't eligible for; otherwise it is a blocking pair, which the stability check should have caught: investigate the run.
2. **"We want a 'spot round' where leftover seats are sold first come, first served."** Possible, but publish it as a different mechanism; better: one more DA round on the leftovers with fresh lists.
3. **"A court orders 50 extra seats in one program after round 2."** Change the seat matrix for round 3 and rerun; with lists only shrinking, nobody loses a seat, and the extra seats cascade improvements.
4. **"Mock allocation results were very different from round 1."** Expected if many candidates changed lists after the mock; show the input snapshot date and the last ranks so people understand.
5. **"Make the run ten times faster."** It already takes seconds; spend the effort on two independent runs and the audit trail instead.

## 19. Practice tasks and quick revision
**Practice:** [day-123-practice-problems.md](day-123-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Add EWS and a female-supernumerary pool to the lab's seat matrix and rules; rerun the checks.
2. Add a "seat conversion" step before round 3 (unfilled category seats become OPEN) and prove no downgrade still holds.
3. Write the explanation feature: for each candidate, the last rank admitted to every pool above their seat.

**Quick revision:**
- Ranks: score, then a fixed tie-break; category rank = the same order inside the category.
- Pools: (program, OPEN) then (program, category); OPEN by common rank, category by category rank.
- Deferred acceptance: propose, keep the best, reject the rest, repeat; stable and candidate-optimal; = serial dictatorship with one ranking.
- Rounds: freeze / float / slide keep the held seat last; lists only shrink; withdrawn seats return.
- Checks: capacity, eligibility, stability, two algorithms agree, no downgrade, freeze, slide.
- Results day: precomputed static pages on a CDN; publish input and output hashes.
