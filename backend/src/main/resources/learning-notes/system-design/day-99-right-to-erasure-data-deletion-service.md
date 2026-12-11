# System Design Day 99: A Right-to-Erasure (Data Deletion) Service, like the account-deletion pipelines at Meta, Google, Uber or any company under GDPR and CCPA (when a user asks to be forgotten, find **every copy** of their personal data across dozens of stores (databases, caches, search indexes, the data warehouse, media, logs, backups), delete it **within the legal deadline**, make sure it **never comes back** from replays, backfills or restores, and **don't delete anyone else's data** along the way)

**Goal:**
- Design a deletion service end to end: request intake and identity checks, a grace period with undo, legal holds, a **data map** of where personal data lives, an orchestrator that fans out one task per store with retries, **tombstones** that stop resurrection, **re-applying deletions after a restore**, **crypto-shredding** for backups, TTLs for logs, and verification with an audit trail.
- Understand why "send a DELETE to each service" is not enough. Asynchronous copies (CDC, warehouse batches and backfills), disaster restores and long-lived backups all bring data back. Shared objects (group chats) must not be cascaded. A task that was sent is not a task that was done.
- Know the numbers: requests and rows a day, the time a heavy user takes under a per-store deletion budget, the size of tombstones and of a Bloom filter for the write path, per-user keys for crypto-shredding, and what AES-GCM and the lookups cost in Java.
- Ready for: "Design GDPR account deletion for a large social network", "How do you delete a user's data from backups?", "How do you make sure deleted data doesn't come back?", "What about data shared with other users?", "How do you prove you deleted it?", "A store is down for three days; does the deadline slip?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real deletion system was involved:
  - The sizes and rates are my assumptions.
  - The simulation is a seeded model.
  - What I say about GDPR, CCPA and named companies' systems is as I know them. It is not legal advice.
- `EraseEstimates` and `EraseSim` print the same output every run: the same md5 on 6 runs (`fdbe39f7` and `e1a29991`), and the pasted outputs are a 7th run.
- `EraseBench` times the tombstone lookups, AES-GCM and index lookups. Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`EraseSim`), with its checks:** 400 seeded worlds, each with 30 users over 90 days, in one-hour steps.
  - **The stores:** a primary database (profiles, posts, photo records, messages in shared threads), a search index fed by CDC 1 to 3 hours late, a warehouse fed by a daily batch from a raw event log kept 30 days, a media store, a cache filled by reads, daily disk snapshots (kept 7 days) and weekly logical exports (kept 35 days, each user's rows under that user's key).
  - **The requests:** 35% of users ask to be deleted. There is a 14-day grace period, 10% of requesters cancel during it, and 10% of the rest hit a legal hold.
  - **What goes wrong:** deletion tasks fail 30% of the time at random. In 40% of worlds one store is down for 1 to 3 days. Some days the warehouse is backfilled from the last 30 days of the raw log, and some days the primary is restored from a 1- to 6-day-old snapshot.
  - **The checks:**
    - **Completeness:** after each deadline, none of the user's data is left in any store, including the raw log and any export whose key still exists.
    - **No over-deletion:** everything the policy says should survive is still in the primary (everyone else's items, threads with their remaining members, and all data of cancelled and held users).
    - **The truth is kept separately:** it follows the policy (grace, cancel, hold), not the code under test.
  - **8 planted bugs** must each fail a check.
- **What I changed after a run:**
  - **The truth wasn't independent.** My first version updated the truth inside the code that executes deletions, so `IGNORE_HOLD` and `IGNORE_CANCEL` were only caught by luck. The truth now follows the policy on its own.
  - **The correct pipeline failed its own check.** The first correct run reported 183 over-deletions in 104 worlds. The thread check compared exact member lists, so a thread still holding a user whose primary task hadn't run yet looked wrong. It now checks that every member the truth keeps is still there. A member who should be gone is the completeness check's job.
  - **It was too slow.** The first full run took 1 min 42 s, longer than the build allows. Snapshots are now copied only on the days a restore will use them, with the disasters drawn when each world is created. Checks run every third day instead of daily, and the run uses 400 worlds instead of 600. The model is otherwise unchanged.
  - **The counts changed with the speed-up.** Drawing the disasters up front changed the random stream, so the numbers differ from the first full run (for example, 551 restores in 400 worlds, against 902 in 600 before).
  - **`EraseBench`'s first memory reading for `HashSet<Long>` came out negative,** because it was taken late and GC noise swamped it. It is now measured right after building the set.
  - All of these changes came before the md5 runs.
- **What the runs showed:**
  - **Sizing:** 1 billion accounts give about 33,000 requests a day and 790 million rows deleted a day, 80% of them belonging to the 0.1% of heavy users. 36 million tombstones fit in a 65 MB Bloom filter, and per-user keys for 1 billion users take 64 GB.
  - **Correctness:** 3,751 deletions executed across 551 restores and 1,455 backfills, with 0 data left after any deadline, 0 over-deletions and 0 late.
  - **Speed:** completion took a median of 1 hour, p99 31 hours and at worst 103 hours (a 3-day outage). The least slack before a deadline was 11.7 days.
  - **Planted bugs:** all 8 were caught.
  - **Timed:**
    - Checking 10M ids against 4M tombstones took 360–396 ms with a `HashSet<Long>` (259 MB), 360–394 ms with a 7.5 MB Bloom filter, and 2,126–2,258 ms with binary search on a 32 MB sorted array.
    - AES-256-GCM encrypted 1 KB records at 1,290–1,418 MB/s.
    - Finding a user's rows took 1.53–1.79 ms by full scan and well under a millisecond with an owner index.
- It builds on Day 59 (change data capture: the copies you must chase), Day 98 (backups and point-in-time recovery: why backups outlive deadlines), Day 58 (key management: per-user keys), Day 77 (authentication: verifying who asks), Day 95 (fine-grained authorization: who owns what), Day 53 (workflow orchestration) and Day 49 (distributed caches).

---

## 1. The problem
> **In one line:** when a person asks to be forgotten, make every copy of their personal data disappear within the deadline and stay gone, without touching anyone else's data.
>
> **Picture:** moving out of a shared house. You take your things from every room, the shed and the storage unit. You leave the shared sofa because your housemates still use it. You hand back your key so nobody can let you back in. You make sure the removal van doesn't return tomorrow with yesterday's inventory.

- **Who:** users (deleting an account, or a request under GDPR Article 17 or the CCPA); the privacy and legal team (deadlines, exceptions, proof); every engineering team that stores user data (each must delete its copy); regulators and auditors.
- **The deadline, as I know the rules:** GDPR says "without undue delay", and within one month of the request, extendable by two more months for complex cases. The CCPA gives 45 days, extendable by 45. Many companies add a voluntary grace period (14 to 30 days) during which the user can change their mind.
- **Why this is a system and not a `DELETE` statement:** a large company keeps personal data in hundreds of places, owned by different teams, many of them asynchronous copies, plus backups that are immutable by design. The hard parts are finding every copy, doing it reliably at scale, keeping deleted data from flowing back in, and proving it.
- **The core tensions:**
  - Deleting fast against deleting safely: an over-eager cascade wipes other people's data, and a deletion can't be undone.
  - Deleting everywhere against keeping backups that exist to undo deletions.
  - Meeting the deadline against protecting databases from huge deletes.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Personal data** | Anything that identifies a person or can be linked to them: profile, content, messages, device ids, IPs, location, derived features, logs keyed by user id. |
| **Erasure request** | A verified ask to delete one person's data. It has a received time, a deadline, a state (grace, held, executing, done, cancelled) and an audit trail. |
| **Grace period** | Time between the request and execution when the account is deactivated but restorable (14 days here). Logging in cancels. |
| **Legal hold** | An obligation to keep some data (litigation, a fraud investigation, tax records). Deletion of that data waits until the hold is released. |
| **Data map / inventory** | A registry of every store and field holding personal data: which key identifies the user, who owns it, and how deletion happens (a handler, a TTL or crypto-shredding). New stores must register before launch. |
| **Ownership graph** | Which objects belong to whom, with edges marked **deep** (delete with the owner: posts, photos), **shallow** (just remove the link: a like on someone else's post) or **shared / ref-counted** (delete only when the last owner is gone: a group thread). Meta's DELF system annotates its data model this way, as I know it. |
| **Orchestrator** | The service that turns a request into one task per store, retries failures with backoff, tracks completion and escalates anything that would miss the deadline. |
| **Tombstone** | A durable record "user X is deleted, since T". Write paths, CDC consumers and batch loaders check it and drop that user's data, so late or replayed events can't recreate it. |
| **Re-apply after restore** | After restoring a store from a backup taken before some deletions, run those deletions again (all tombstoned users) before serving traffic. |
| **Crypto-shredding** | Encrypt each user's data under that user's own key and delete the key to erase. Every copy, including immutable backups, becomes unreadable at once. |
| **TTL as deletion** | Data that expires on its own (raw logs kept 30 days, a 24-hour cache) is compliant if it always expires before the deadline. That holds only if the user stops producing new data at request time. |
| **Verification** | Independent scans that look for deleted ids after completion, plus an audit log of what each store deleted, keyed by a hashed id, not the personal data itself. |

## 3. Step 1: requirements
**Functional:**
- Accept erasure requests from the app, support, or a legal portal, after verifying identity (a signed-in session plus re-authentication, or a verified email for people without an account).
- Deactivate at once, wait out the grace period, and allow cancellation.
- Respect legal holds per user and per data category.
- Delete or anonymise all personal data in every registered store by the deadline: primary data, derived data (search, recommendations, ML features), analytics, media, caches, logs and backups.
- Keep shared objects for the other participants, while removing this user's contributions or pseudonymising them, by policy.
- Prevent resurrection: replays, backfills, restores, offline clients syncing old copies.
- Show the user their status. Give auditors per-request, per-store proof.

**Non-functional:**
- **Correctness first:** no over-deletion (irreversible) and no forgotten copy (illegal).
- **Deadline:** 30 days from the request here (14 grace + 16 execution), with alerts long before.
- **Throughput:** about 33,000 requests a day, spikes of 10×, and heavy users with tens of millions of rows. Deletion must not hurt production latency, so it is rate-limited per store.
- **Reliability:** idempotent handlers (a retried task must be safe), durable state, and survival of store outages of days.
- **Security:** the audit log has no personal data; access to the request queue is restricted; deletion keys are protected like any key.

**Out of scope:** the legal decision on each exception (we model the result as holds); data held by third-party processors (they get a forwarded request and a contract deadline).

## 4. Step 2: estimates
> **In one line:** requests are few (under one a second) but the rows are many and lopsided, so the work is sized by heavy users and per-store budgets, not by request rate.
>
> **Picture:** a removals company that gets only a few jobs a day, but some of them are mansions.

```java
public class EraseEstimates {                                                    // System Design Day 99: sizing a right-to-erasure (data deletion) service; every input is an assumption
    static void p(String label, String value) { System.out.printf("%-92s %s%n", label, value); }
    public static void main(String[] a) {
        System.out.println("== 1. Requests ==");
        double users = 1e9, monthly = 0.001;                                      // 1 billion accounts; 0.1% ask to be deleted each month
        double req = users * monthly;
        p("deletion requests a month (1B accounts x 0.1%)", String.format("%,.0f", req));
        p("a day (30-day month), and a second on average", String.format("%,.0f/day = %.2f/s", req / 30, req / 30 / 86_400));
        p("a day after a privacy scandal (10x for a week)", String.format("%,.0f/day", req / 30 * 10));
        double cancel = 0.05;
        p("cancelled inside the 14-day grace period (5%), so executed a day", String.format("%,.0f", req / 30 * (1 - cancel)));

        System.out.println("\n== 2. Rows to delete ==");
        double stores = 40, rowsTypical = 5_000, rowsHeavyShare = 0.001, rowsHeavy = 20_000_000;   // a typical user has 5,000 rows over 40 stores; 1 in 1,000 has 20M (a big creator)
        double perDay = req / 30 * (1 - cancel);
        double rowsDay = perDay * ((1 - rowsHeavyShare) * rowsTypical + rowsHeavyShare * rowsHeavy);
        p("average rows per executed request (99.9% x 5,000 + 0.1% x 20,000,000)", String.format("%,.0f", (1 - rowsHeavyShare) * rowsTypical + rowsHeavyShare * rowsHeavy));
        p("rows deleted a day, all stores", String.format("%,.0f = %,.0f rows/s", rowsDay, rowsDay / 86_400));
        p("share of those rows that belong to the 0.1% heavy users", String.format("%.0f%%", 100 * rowsHeavyShare * rowsHeavy / ((1 - rowsHeavyShare) * rowsTypical + rowsHeavyShare * rowsHeavy)));
        double chunk = 1_000, chunkMs = 50, perStoreRate = chunk / (chunkMs / 1000);
        p("one store's deletion budget: chunks of 1,000 rows, one every 50 ms", String.format("%,.0f rows/s", perStoreRate));
        double heavyPerStore = rowsHeavy / stores;
        p("a heavy user's rows in one store (20M / 40), and the time at that budget", String.format("%,.0f rows, %.0f s", heavyPerStore, heavyPerStore / perStoreRate));
        p("the same user if one store holds 80% of the rows (16M)", String.format("%,.0f s = %.1f h", 16e6 / perStoreRate, 16e6 / perStoreRate / 3600));

        System.out.println("\n== 3. Tombstones and the write-path check ==");
        double years = 3, tombBytes = 16;                                         // keep a tombstone (8-byte id + 8-byte time) for 3 years
        double tombs = req * 12 * years;
        p("tombstones kept for 3 years (12M a year)", String.format("%,.0f", tombs));
        p("as a sorted id + time table at 16 bytes each", String.format("%,.0f MB", tombs * tombBytes / 1e6));
        double fpp = 0.001, bitsPer = -Math.log(fpp) / (Math.log(2) * Math.log(2)), k = Math.round(bitsPer * Math.log(2));
        p("Bloom filter for a 0.1% false-positive rate: bits per id, hash functions", String.format("%.1f bits, k = %.0f", bitsPer, k));
        p("Bloom filter size for all tombstones", String.format("%,.0f MB", tombs * bitsPer / 8 / 1e6));
        double writes = 2e6;                                                      // writes a second across the fleet that carry a user id
        p("writes a second that must be checked (2M/s); with the Bloom filter, false positives a second", String.format("%,.0f", writes * fpp));

        System.out.println("\n== 4. Backups: why crypto-shredding ==");
        double retention = 35, deadline = 30;
        double grace = 14;
        p("a 35-day backup taken just before deletion runs (day 14) is still there on day", String.format("%.0f, %.0f days past the 30-day deadline", grace + retention, grace + retention - deadline));
        p("a 7-day disk snapshot taken on day 14 expires on day", String.format("%.0f, before the deadline (re-apply deletions after a restore)", grace + 7));
        double keyBytes = 32 + 32;                                                // a 256-bit data key, wrapped, plus id
        p("one data key per user: 1B keys x 64 bytes", String.format("%,.0f GB", users * keyBytes / 1e9));
        double reads = 5e6, hit = 0.99;
        p("reads a second that need a user's key (5M/s); key-cache misses at a 99% hit rate", String.format("%,.0f/s", reads * (1 - hit)));
        p("deleting one key makes that user's rows in every backup unreadable: keys deleted a day", String.format("%,.0f", perDay));

        System.out.println("\n== 5. Verification ==");
        double sample = 0.01, storesScan = stores;
        p("re-check 1% of completed requests in every store a day (lookups)", String.format("%,.0f", perDay * sample * storesScan));
        p("audit log a year: one row per request per store at 100 bytes", String.format("%,.0f GB", req * 12 * stores * 100 / 1e9));
    }
}
```

Real output (JDK 21):

```text
== 1. Requests ==
deletion requests a month (1B accounts x 0.1%)                                               1,000,000
a day (30-day month), and a second on average                                                33,333/day = 0.39/s
a day after a privacy scandal (10x for a week)                                               333,333/day
cancelled inside the 14-day grace period (5%), so executed a day                             31,667

== 2. Rows to delete ==
average rows per executed request (99.9% x 5,000 + 0.1% x 20,000,000)                        24,995
rows deleted a day, all stores                                                               791,508,333 = 9,161 rows/s
share of those rows that belong to the 0.1% heavy users                                      80%
one store's deletion budget: chunks of 1,000 rows, one every 50 ms                           20,000 rows/s
a heavy user's rows in one store (20M / 40), and the time at that budget                     500,000 rows, 25 s
the same user if one store holds 80% of the rows (16M)                                       800 s = 0.2 h

== 3. Tombstones and the write-path check ==
tombstones kept for 3 years (12M a year)                                                     36,000,000
as a sorted id + time table at 16 bytes each                                                 576 MB
Bloom filter for a 0.1% false-positive rate: bits per id, hash functions                     14.4 bits, k = 10
Bloom filter size for all tombstones                                                         65 MB
writes a second that must be checked (2M/s); with the Bloom filter, false positives a second 2,000

== 4. Backups: why crypto-shredding ==
a 35-day backup taken just before deletion runs (day 14) is still there on day               49, 19 days past the 30-day deadline
a 7-day disk snapshot taken on day 14 expires on day                                         21, before the deadline (re-apply deletions after a restore)
one data key per user: 1B keys x 64 bytes                                                    64 GB
reads a second that need a user's key (5M/s); key-cache misses at a 99% hit rate             50,000/s
deleting one key makes that user's rows in every backup unreadable: keys deleted a day       31,667

== 5. Verification ==
re-check 1% of completed requests in every store a day (lookups)                             12,667
audit log a year: one row per request per store at 100 bytes                                 48 GB
```

- **Requests are cheap; rows are not.** 0.39 requests a second is nothing. 790 million rows a day across 40 stores (about 9,200 rows a second) is real load, and 80% of it comes from the 0.1% of heavy users. Plan around chunked, rate-limited deletes, not request throughput.
- **A per-store budget** of 1,000 rows every 50 ms (20,000 rows a second) deletes a typical user in well under a second, and a 16-million-row user in about 800 s in one store. That is fine against a 16-day window, but only if it runs in the background, with chunking and backpressure.
- **Tombstones are small:** 36 million ids in 576 MB as a table, or 65 MB as a Bloom filter at 0.1% false positives. That is small enough to ship to every writer and consumer. A false positive (2,000 a second at 2M writes a second) costs one exact lookup, not a wrongly dropped write.
- **Backups decide the design:**
  - A 35-day backup taken just before execution outlives the deadline by 19 days. You can't edit it, and you shouldn't destroy it (it's for disasters), so you crypto-shred: one key per user, 64 GB for 1 billion users.
  - A 7-day disk snapshot expires before the deadline. It needs only re-apply-after-restore.

## 5. Step 3: the API
```http
POST /v1/erasure-requests                       (re-authenticated user, or support with a verified identity)
  { "subject": "user:8812", "scope": "account", "reason": "user_request" }
  -> 202 { "id": "er_7f3", "state": "GRACE", "executesAt": "2026-12-22T00:00Z", "deadline": "2027-01-07T00:00Z" }
DELETE /v1/erasure-requests/er_7f3              (user signs in during grace) -> 200 { "state": "CANCELLED" }
GET  /v1/erasure-requests/er_7f3                -> { "state": "EXECUTING", "stores": { "primary": "DONE", "search": "RETRYING (attempt 3)", ... } }
POST /v1/legal-holds   { "subject": "user:8812", "categories": ["payments"], "until": null, "case": "LIT-4411" }   (legal team only)
DELETE /v1/legal-holds/{id}                     -> releases; held deletions resume

# what every data-owning service implements (called by the orchestrator)
POST /internal/erase  { "requestId": "er_7f3", "subject": "user:8812", "attempt": 3 }
  -> 200 { "deleted": 12408, "remaining": 0 }   (idempotent: a repeat returns remaining 0)
  -> 202 { "deleted": 50000, "remaining": 1950000, "resumeToken": "..." }   (chunked; call again)
GET  /internal/erase/verify?subject=user:8812   -> { "found": 0 }
```
- **Idempotency** comes from the subject id itself: deleting "all rows of user 8812" twice is safe. Handlers must not fail on "already gone".
- **202 with `remaining`** lets a store delete a heavy user in chunks across many calls, under its own rate limit.
- **The orchestrator never marks a store done on "request sent"**, only on a 200 with `remaining: 0` (the `ACK_ON_SEND` bug).

## 6. Step 4: the data model
```text
erasure_request(id PK, subject_id, state, received_at, executes_at, deadline, cancelled_at, created_by, version)
store_task(request_id, store, state, attempt, next_try_at, deleted_count, last_error, PRIMARY KEY (request_id, store))
legal_hold(id PK, subject_id, categories, case_ref, placed_at, released_at)
tombstone(subject_id PK, deleted_since)                      -- replicated to every region; exported as a Bloom filter
data_map(store PK, owner_team, subject_key, method {HANDLER, TTL, CRYPTO_SHRED}, ttl_days, registered_at)
user_key(subject_id PK, wrapped_key, created_at)            -- in the key service; DELETE = crypto-shred
audit(request_id, store, action, count, at, hashed_subject)  -- no personal data in the audit log
```
- `store_task` has one row per (request, store) from the data map. The orchestrator polls rows whose `next_try_at` has passed.
- `tombstone` is the most important table here. It must be durable and replicated **before** any store task runs, because it is what keeps the data from coming back.
- `data_map` makes deletion part of launching a store: a store with personal data and no deletion method fails the privacy review.

## 7. Step 5: the high-level design
```text
 user / support / legal
        |
   [Erasure API] --> erasure_request (GRACE) --timer--> [Orchestrator] --(1) write tombstone, replicate--> tombstone table + Bloom filter
        ^                                             |   (2) fan out one task per store in data_map
        |                                             v
   cancel (grace)          +------------+-------------+-------------+-------------+--------------+
                           | primary DB | search      | warehouse   | media store | caches       |   ... 40 stores
                           | handler    | handler     | handler     | handler     | handler/TTL  |
                           +------------+-------------+-------------+-------------+--------------+
        retries with backoff; outages wait; escalate if a task would miss the deadline
                                              |
                     all tasks DONE --> (3) delete the user's key (crypto-shred backups/exports) --> (4) audit + verify scans
 resurrection guards:  CDC consumers, batch loaders, backfills and write paths drop tombstoned subjects;
                       restores re-apply all tombstones before serving; raw logs and caches expire well inside the deadline
```
- **The order matters.** First the tombstone, then the store tasks, then the key, then verification.
  - The tombstone first, because a store deleted before the tombstone exists can be refilled by an event already in flight.
  - The key last, because keys may still be needed to read and delete encrypted live data in some stores. Deleting the key early is safe for backups, but you must be sure no store still needs to decrypt the data to find it.

## 8. Deep dive: finding all the data
- **The data map is the hard part.** Deletion is only as good as the inventory.
  - Every store registers at launch which column identifies the user and how it deletes.
  - Lineage tools follow derived data (a warehouse table built from the events table inherits its personal data).
  - Scanners sample stores for unregistered columns that look like user ids, emails or phone numbers.
- **The ownership graph decides what goes:**
  - **Deep edges cascade.** A user's posts and their photos, comments on them, and drafts.
  - **Shallow edges just unlink.** The user's like on someone else's post, or a follow.
  - **Shared objects are ref-counted.** A group thread survives while any member remains. This user's messages are deleted, or pseudonymised as "deleted user" if the product says so. The thread goes only when the last member leaves.
  - In the simulation, `CASCADE_SHARED` (delete every thread the user is in) over-deleted **every** world: other members lost whole conversations, including cancelled and held users' messages.
- **Find the data by owner, not through another store.** `MEDIA_VIA_PRIMARY` found a user's photos by looking up their posts in the primary. If the primary task ran first, there was nothing left to look up and the photos stayed forever: every world failed, 33,935 user-checks.
  - Each store needs its own owner column or index.
  - If a store can't have one, it must be deleted **before** the store that holds the mapping. That is fragile, so prefer the owner column.

## 9. The simulation: correctness under failures, replays and restores
> **In one line:** the correct pipeline left nothing behind after any deadline and deleted nothing it shouldn't, across thousands of failures, outages, backfills and restores; each planted bug broke one of those guarantees.
>
> **Picture:** a fire drill run 400 times with random blocked exits, checked by an inspector who has their own copy of who should have left.

```java
import java.util.*;

public class EraseSim {                                                         // System Design Day 99: a right-to-erasure pipeline in seeded worlds, with its checks
    static String BUG = "";
    static boolean DEBUG = false; static int dbg = 0;
    static final int H = 24, DAY = 24, GRACE = 14 * DAY, WINDOW = 16 * DAY, SNAP_KEEP = 7 * DAY, EXPORT_KEEP = 35 * DAY, LOG_KEEP = 30 * DAY, CACHE_TTL = 24;
    static final int PRIMARY = 0, SEARCH = 1, WAREHOUSE = 2, MEDIA = 3, CACHE = 4;
    static final String[] STORE = {"primary", "search", "warehouse", "media", "cache"};

    // an item: a profile, a post, a photo (belongs to a post) or a message (in a thread)
    record Item(long id, char kind, int owner, int parent) {}
    record Event(int time, Item item) {}

    static class World {
        final Random r; final int users, days;
        // the stores
        Map<Long, Item> primary = new HashMap<>(); Map<Integer, Set<Integer>> threads = new HashMap<>();
        Map<Long, Integer> search = new HashMap<>(), warehouse = new HashMap<>(), media = new HashMap<>();
        Map<Integer, Integer> cache = new HashMap<>();                          // user -> expiry hour
        ArrayDeque<Event> rawLog = new ArrayDeque<>();                           // the event log, kept 30 days
        List<Event> cdcPending = new ArrayList<>();                              // events on their way to search
        record Snap(int time, Map<Long, Item> items, Map<Integer, Set<Integer>> threads, Set<Long> truth, Map<Integer, Set<Integer>> truthThreads) {}
        Map<Integer, Snap> snaps = new HashMap<>(); Map<Integer, Integer> restoreAt = new HashMap<>(); Set<Integer> needSnap = new HashSet<>();
        record Export(int time, Set<Integer> users) {}
        List<Export> exports = new ArrayList<>();
        Set<Integer> keys = new HashSet<>();                                     // per-user data keys for the exports
        Set<Integer> tomb = new HashSet<>();
        // requests
        int[] reqAt, cancelAt, holdFrom, holdTo, execAt, doneAt, deadline;
        boolean[] executing, policyErased; int[] policyDeadline;
        record Task(int user, int store, int attempt, int due) {}
        List<Task> tasks = new ArrayList<>();
        int outageStore = -1, outageFrom = -1, outageTo = -1;
        // the truth, kept separately: what must still exist
        Set<Long> truth = new HashSet<>(); Map<Integer, Set<Integer>> truthThreads = new HashMap<>(); Set<Integer> erased = new HashSet<>();
        // results
        int notGone = 0, overDeleted = 0, overCancelled = 0, overHeld = 0, late = 0, attempts = 0, restores = 0, backfills = 0, requests = 0, cancels = 0, holds = 0;
        List<Integer> completion = new ArrayList<>(); int minSlack = Integer.MAX_VALUE;
        Map<String, Integer> notGoneWhere = new TreeMap<>();
        long nextId = 1;

        World(long seed, int users, int days) {
            r = new Random(seed); this.users = users; this.days = days;
            int n = users;
            reqAt = new int[n]; cancelAt = new int[n]; holdFrom = new int[n]; holdTo = new int[n]; execAt = new int[n]; doneAt = new int[n]; deadline = new int[n]; executing = new boolean[n]; policyErased = new boolean[n]; policyDeadline = new int[n];
            Arrays.fill(reqAt, -1); Arrays.fill(cancelAt, -1); Arrays.fill(holdFrom, -1); Arrays.fill(holdTo, -1); Arrays.fill(execAt, -1); Arrays.fill(doneAt, -1); Arrays.fill(deadline, -1); Arrays.fill(policyDeadline, -1);
            for (int u = 0; u < n; u++) {
                keys.add(u); if (u == 0) profileId = new long[n]; profileId[u] = nextId; write(0, new Item(nextId++, 'U', u, -1));
                if (r.nextInt(100) < 35) {                                         // 35% of users ask to be deleted at some point in the first 60% of the run
                    requests++; reqAt[u] = DAY + r.nextInt(days * DAY * 6 / 10);
                    if (r.nextInt(100) < 10) { cancels++; cancelAt[u] = reqAt[u] + 1 + r.nextInt(GRACE - 1); }
                    else if (r.nextInt(100) < 10) { holds++; holdFrom[u] = reqAt[u] + r.nextInt(GRACE + 5 * DAY); holdTo[u] = holdFrom[u] + DAY * (2 + r.nextInt(20)); }
                }
            }
            for (int t = 0; t < users / 3; t++) {                                    // shared threads with 2 to 4 participants
                Set<Integer> p = new TreeSet<>(); int k = 2 + r.nextInt(3); while (p.size() < k) p.add(r.nextInt(users));
                threads.put(t, new TreeSet<>(p)); truthThreads.put(t, new TreeSet<>(p));
            }
            for (int d = 2; d < days; d++) if (r.nextInt(60) == 0) {             // disasters are drawn up front, so only the snapshots they use are copied
                int age = 1 + r.nextInt(Math.min(6, d - 1)); restoreAt.put(d * DAY + 12, (d - age) * DAY); needSnap.add((d - age) * DAY);
            }
            if (r.nextInt(100) < 40) { outageStore = r.nextInt(5); outageFrom = r.nextInt(days * DAY); outageTo = outageFrom + DAY * (1 + r.nextInt(3)); }
        }
        boolean active(int u, int now) { return reqAt[u] < 0 || now < reqAt[u] || (cancelAt[u] >= 0 && now >= cancelAt[u]); }
        boolean onHold(int u, int now) { return holdFrom[u] >= 0 && now >= holdFrom[u] && now < holdTo[u]; }

        void write(int now, Item it) {                                           // a write to the primary, its event, and the truth
            if (tomb.contains(it.owner())) return;                               // the write path refuses tombstoned users
            primary.put(it.id(), it); truth.add(it.id()); known.put(it.id(), it);
            Event e = new Event(now, it); rawLog.add(e); cdcPending.add(e);
            if (it.kind() == 'F') media.put(it.id(), it.owner());
        }

        void hour(int now) {
            // 1. activity
            for (int k = 0; k < 3; k++) {
                int u = r.nextInt(users);
                if (!active(u, now)) continue;
                int c = r.nextInt(10);
                if (c < 4) { Item p = new Item(nextId++, 'P', u, -1); write(now, p); if (r.nextBoolean()) write(now, new Item(nextId++, 'F', u, (int) p.id())); }
                else if (c < 8) {
                    int t = r.nextInt(threads.size() + 1);
                    Set<Integer> ps = threads.get(t);
                    if (ps != null && ps.contains(u)) write(now, new Item(nextId++, 'M', u, t));
                } else { int v = r.nextInt(users); if (primaryHasProfile(v)) cache.put(v, now + CACHE_TTL); }   // a read fills the cache
            }
            cache.values().removeIf(exp -> exp <= now);
            // 2. CDC to search, 1 to 3 hours late; consumers drop tombstoned users
            Iterator<Event> it = cdcPending.iterator();
            while (it.hasNext()) {
                Event e = it.next();
                if (now - e.time() >= 1 + (int) (e.item().id() % 3)) {
                    if (e.item().kind() == 'P' && (BUG.equals("NO_TOMBSTONE") || !tomb.contains(e.item().owner()))) search.put(e.item().id(), e.item().owner());
                    it.remove();
                }
            }
            // 3. raw log retention; warehouse daily batch at 02:00; sometimes a 30-day backfill
            while (!rawLog.isEmpty() && rawLog.peekFirst().time() <= now - LOG_KEEP) rawLog.pollFirst();
            if (now % DAY == 2) ingest(now - DAY - 2, now);
            if (now % DAY == 3 && r.nextInt(25) == 0) { backfills++; ingest(now - LOG_KEEP, now); }
            // 4. snapshots and exports
            if (now % DAY == 0) {
                if (needSnap.contains(now)) snaps.put(now, new Snap(now, new HashMap<>(primary), copy(threads), new HashSet<>(truth), copy(truthThreads)));
                snaps.keySet().removeIf(t -> t <= now - SNAP_KEEP);             // (a real system keeps all 7; only the ones a restore will use are copied here)
                if (now % (7 * DAY) == 0) {
                    Set<Integer> us = new TreeSet<>(); for (Item x : primary.values()) us.add(x.owner());
                    exports.add(new Export(now, us)); exports.removeIf(x -> x.time() <= now - EXPORT_KEEP);
                }
            }
            // 5. sometimes a disaster: restore the primary from a 1-6 day old snapshot, then re-apply deletions
            if (restoreAt.containsKey(now)) {
                restores++;
                Snap s = snaps.get(restoreAt.get(now));
                primary = new HashMap<>(s.items()); threads = copy(s.threads());
                truth = new HashSet<>(s.truth()); truthThreads = copy(s.truthThreads());
                for (int u : erased) truthErase(u);
                if (!BUG.equals("NO_REAPPLY_AFTER_RESTORE")) for (int u : tomb) purgePrimary(u);
            }
            // 6. requests: grace period, holds, execution
            for (int u = 0; u < users; u++)                                     // the truth follows the policy, not the code under test
                if (reqAt[u] >= 0 && !policyErased[u] && now >= reqAt[u] + GRACE && !(cancelAt[u] >= 0 && now >= cancelAt[u]) && !onHold(u, now)) {
                    policyErased[u] = true; policyDeadline[u] = now + WINDOW; erased.add(u); truthErase(u);
                }
            for (int u = 0; u < users; u++) {
                if (reqAt[u] < 0 || executing[u]) continue;
                if (cancelAt[u] >= 0 && now >= cancelAt[u] && !BUG.equals("IGNORE_CANCEL")) continue;
                if (now < reqAt[u] + GRACE) continue;
                if (onHold(u, now) && !BUG.equals("IGNORE_HOLD")) continue;
                executing[u] = true; execAt[u] = now; deadline[u] = now + WINDOW;
                tomb.add(u);
                for (int st = 0; st < 5; st++) tasks.add(new Task(u, st, 0, now));
            }
            // 7. run due tasks; failures retry with backoff 1, 2, 4 ... capped at 24 hours
            List<Task> next = new ArrayList<>();
            for (Task t : tasks) {
                if (t.due() > now) { next.add(t); continue; }
                attempts++;
                boolean down = t.store() == outageStore && now >= outageFrom && now < outageTo;
                boolean ok = !down && r.nextInt(100) >= 30;
                if (ok) handle(t.user(), t.store(), now);
                if (!ok && !BUG.equals("ACK_ON_SEND")) next.add(new Task(t.user(), t.store(), t.attempt() + 1, now + Math.min(24, 1 << Math.min(t.attempt(), 5))));
            }
            tasks = next;
            boolean[] busy = new boolean[users]; for (Task t : tasks) busy[t.user()] = true;
            for (int u = 0; u < users; u++) if (executing[u] && doneAt[u] < 0) {
                if (!busy[u]) {
                    doneAt[u] = now; completion.add(now - execAt[u]); minSlack = Math.min(minSlack, deadline[u] - now);
                    if (now > deadline[u]) late++;
                    if (!BUG.equals("KEEP_KEYS")) keys.remove(u);                     // crypto-shredding: the exports become unreadable for u
                }
            }
            // 8. checks at 23:00 every third day (and once more at the end)
            if (now % (3 * DAY) == 23) check(now);
        }
        boolean primaryHasProfile(int u) { return primary.containsKey(profileId[u]); }
        long[] profileId;
        void ingest(int from, int now) { for (Event e : rawLog) if (e.time() >= from && e.time() < now && (BUG.equals("NO_TOMBSTONE") || !tomb.contains(e.item().owner()))) warehouse.put(e.item().id(), e.item().owner()); }
        static Map<Integer, Set<Integer>> copy(Map<Integer, Set<Integer>> m) { Map<Integer, Set<Integer>> c = new HashMap<>(); m.forEach((k, v) -> c.put(k, new TreeSet<>(v))); return c; }

        void truthErase(int u) {                                                 // the independent truth: what erasing u removes
            truth.removeIf(id -> { Item x = known.get(id); return x != null && x.owner() == u; });
            for (Set<Integer> p : truthThreads.values()) p.remove(u);
            truthThreads.values().removeIf(Set::isEmpty);
        }
        final Map<Long, Item> known = new HashMap<>();                           // every item ever created (for the truth)

        void purgePrimary(int u) {
            primary.values().removeIf(x -> x.owner() == u && x.kind() != 'M');
            if (BUG.equals("CASCADE_SHARED")) {                                  // wrong: delete every thread u is in, with everyone's messages
                Set<Integer> gone = new HashSet<>();
                for (var e : threads.entrySet()) if (e.getValue().contains(u)) gone.add(e.getKey());
                threads.keySet().removeAll(gone);
                primary.values().removeIf(x -> x.kind() == 'M' && (x.owner() == u || gone.contains(x.parent())));
            } else {                                                              // right: delete u's messages, leave the thread; drop it when nobody is left
                primary.values().removeIf(x -> x.kind() == 'M' && x.owner() == u);
                for (Set<Integer> p : threads.values()) p.remove(u);
                Set<Integer> empty = new HashSet<>();
                for (var e : threads.entrySet()) if (e.getValue().isEmpty()) empty.add(e.getKey());
                threads.keySet().removeAll(empty);
            }
        }
        void handle(int u, int store, int now) {
            switch (store) {
                case PRIMARY -> purgePrimary(u);
                case SEARCH -> search.values().removeIf(o -> o == u);
                case WAREHOUSE -> warehouse.values().removeIf(o -> o == u);
                case MEDIA -> {
                    if (BUG.equals("MEDIA_VIA_PRIMARY")) {                           // wrong: find u's photos by looking them up in the primary
                        Set<Long> ids = new HashSet<>(); for (Item x : primary.values()) if (x.owner() == u && x.kind() == 'F') ids.add(x.id());
                        media.keySet().removeAll(ids);
                    } else media.values().removeIf(o -> o == u);                     // right: the media store indexes its own owner column
                }
                case CACHE -> cache.remove(u);
            }
        }

        void check(int now) {
            Set<Integer> inPrimary = new HashSet<>(), inThreads = new HashSet<>(), inLog = new HashSet<>(), inExports = new HashSet<>();
            for (Item x : primary.values()) inPrimary.add(x.owner());
            for (Set<Integer> p : threads.values()) inThreads.addAll(p);
            for (Event e : rawLog) inLog.add(e.item().owner());
            for (Export x : exports) inExports.addAll(x.users());
            Set<Integer> inSearch = new HashSet<>(search.values()), inWarehouse = new HashSet<>(warehouse.values()), inMedia = new HashSet<>(media.values());
            for (int u = 0; u < users; u++) {
                if (policyDeadline[u] < 0 || now < policyDeadline[u]) continue;
                String where = null;
                if (inPrimary.contains(u)) where = "primary";
                if (inThreads.contains(u)) where = "primary threads";
                if (inSearch.contains(u)) where = "search";
                if (inWarehouse.contains(u)) where = "warehouse";
                if (inMedia.contains(u)) where = "media";
                if (cache.containsKey(u)) where = "cache";
                if (inLog.contains(u)) where = "raw log";
                if (inExports.contains(u) && keys.contains(u)) where = "readable export";
                if (where != null) { notGone++; notGoneWhere.merge(where, 1, Integer::sum); }
            }
            // over-deletion: everything in the truth must still be in the primary (checked against the holder's status)
            for (long id : truth) if (!primary.containsKey(id)) {
                Item x = known.get(id); int o = x.owner();
                if (DEBUG && dbg++ < 5) System.out.println("OVER t=" + now + " " + x + " owner req=" + reqAt[o] + " cancel=" + cancelAt[o] + " exec=" + execAt[o] + " restores=" + restores + " tomb=" + tomb.contains(o));
                if (cancelAt[o] >= 0) overCancelled++; else if (holdFrom[o] >= 0) overHeld++; else overDeleted++;
            }
            for (var e : truthThreads.entrySet()) {                              // a thread must survive with everyone the truth still has in it
                Set<Integer> got = threads.get(e.getKey());
                if (got == null || !got.containsAll(e.getValue())) overDeleted++;
            }
        }
    }

    static final class Result { long worlds, failing, notGone, over, overC, overH, late, attempts, restores, backfills, requests, cancels, holds, executed; List<Integer> comp = new ArrayList<>(); int minSlack = Integer.MAX_VALUE; Map<String, Integer> where = new TreeMap<>(); }

    static Result run(int worlds, long seed0) {
        Result res = new Result();
        for (int w = 0; w < worlds; w++) {
            World wd = new World((seed0 + w) * 0x9E3779B97F4A7C15L, 30, 90);
            for (int h = 0; h < wd.days * DAY; h++) wd.hour(h);
            wd.check(wd.days * DAY - 1 + 24 * 30);                               // a last check, as if far in the future (only deadlines passed count)
            res.worlds++; boolean bad = wd.notGone + wd.overDeleted + wd.overCancelled + wd.overHeld > 0; if (bad) res.failing++;
            res.notGone += wd.notGone; res.over += wd.overDeleted; res.overC += wd.overCancelled; res.overH += wd.overHeld; res.late += wd.late; res.attempts += wd.attempts;
            res.restores += wd.restores; res.backfills += wd.backfills; res.requests += wd.requests; res.cancels += wd.cancels; res.holds += wd.holds;
            for (int u = 0; u < wd.users; u++) if (wd.execAt[u] >= 0) res.executed++;
            res.comp.addAll(wd.completion); res.minSlack = Math.min(res.minSlack, wd.minSlack); wd.notGoneWhere.forEach((k, v) -> res.where.merge(k, v, Integer::sum));
        }
        return res;
    }
    static int pct(List<Integer> v, double p) { List<Integer> s = new ArrayList<>(v); Collections.sort(s); return s.isEmpty() ? 0 : s.get((int) Math.ceil(p * s.size()) - 1); }

    public static void main(String[] a) {
        System.out.println("== 1. The correct pipeline, 400 worlds (30 users, 90 days each) ==");
        Result r = run(400, 99_000);
        System.out.printf("requests %,d: cancelled in the grace period %,d, with a legal hold %,d; deletions executed %,d%n", r.requests, r.cancels, r.holds, r.executed);
        System.out.printf("disasters: %,d primary restores from a snapshot, %,d warehouse backfills of 30 days%n", r.restores, r.backfills);
        System.out.printf("task attempts %,d for %,d tasks (%.2f per task; 30%% fail at random, plus outages)%n", r.attempts, r.executed * 5, (double) r.attempts / (r.executed * 5));
        System.out.printf("hours from execution to all 5 stores confirmed: p50 %d, p99 %d, max %d; least slack before the deadline %.1f days; late %d%n",
            pct(r.comp, 0.5), pct(r.comp, 0.99), pct(r.comp, 1.0), r.minSlack / 24.0, r.late);
        System.out.printf("checks: data still present after the deadline %,d user-checks; over-deleted %,d item-checks (of cancelled users %,d, of held users %,d); failing worlds %d of %d%n",
            r.notGone, r.over, r.overC, r.overH, r.failing, r.worlds);

        System.out.println("\n== 2. Planted bugs (400 worlds each) ==");
        String[] bugs = {"NO_TOMBSTONE", "NO_REAPPLY_AFTER_RESTORE", "CASCADE_SHARED", "ACK_ON_SEND", "IGNORE_HOLD", "IGNORE_CANCEL", "KEEP_KEYS", "MEDIA_VIA_PRIMARY"};
        int caught = 0;
        for (String b : bugs) {
            BUG = b; Result x = run(400, 99_000); BUG = "";
            if (x.failing > 0) caught++;
            System.out.printf("%-26s failing worlds %3d; not gone %,d user-checks %s; over-deleted %,d item-checks (cancelled %,d, held %,d)%n", b, x.failing, x.notGone, x.where, x.over, x.overC, x.overH);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. The correct pipeline, 400 worlds (30 users, 90 days each) ==
requests 4,163: cancelled in the grace period 412, with a legal hold 355; deletions executed 3,751
disasters: 551 primary restores from a snapshot, 1,455 warehouse backfills of 30 days
task attempts 26,828 for 18,755 tasks (1.43 per task; 30% fail at random, plus outages)
hours from execution to all 5 stores confirmed: p50 1, p99 31, max 103; least slack before the deadline 11.7 days; late 0
checks: data still present after the deadline 0 user-checks; over-deleted 0 item-checks (of cancelled users 0, of held users 0); failing worlds 0 of 400

== 2. Planted bugs (400 worlds each) ==
NO_TOMBSTONE               failing worlds 356; not gone 19,365 user-checks {warehouse=19365}; over-deleted 0 item-checks (cancelled 0, held 0)
NO_REAPPLY_AFTER_RESTORE   failing worlds 135; not gone 2,602 user-checks {cache=733, primary=699, primary threads=1170}; over-deleted 0 item-checks (cancelled 0, held 0)
CASCADE_SHARED             failing worlds 400; not gone 0 user-checks {}; over-deleted 292,163 item-checks (cancelled 11,250, held 2,104)
ACK_ON_SEND                failing worlds 400; not gone 30,408 user-checks {cache=1861, media=11468, primary=532, primary threads=1233, search=6281, warehouse=9033}; over-deleted 0 item-checks (cancelled 0, held 0)
IGNORE_HOLD                failing worlds 143; not gone 0 user-checks {}; over-deleted 526 item-checks (cancelled 0, held 21,945)
IGNORE_CANCEL              failing worlds 262; not gone 0 user-checks {}; over-deleted 6,960 item-checks (cancelled 313,418, held 0)
KEEP_KEYS                  failing worlds 400; not gone 19,239 user-checks {readable export=19239}; over-deleted 0 item-checks (cancelled 0, held 0)
MEDIA_VIA_PRIMARY          failing worlds 400; not gone 33,935 user-checks {media=33935}; over-deleted 0 item-checks (cancelled 0, held 0)
8/8 planted bugs caught
```

**What the output shows:**
- **Volume:** 4,163 requests. 412 were cancelled during the grace period and 355 hit a legal hold. 3,751 deletions executed: every request that wasn't cancelled, including all 355 held ones once their holds ended.
- **Disruptions:** 551 restores and 1,455 backfills happened while deletions were in flight.
- **Effort:** 26,828 task attempts for 18,755 tasks, about 1.43 attempts each.
- **Speed:** completion took a median of 1 hour, p99 31 hours and at worst 103 hours (an outage of up to 3 days, plus capped backoff). Even the worst case left 11.7 days of slack, and 0 were late.
- **Checks:** 0 user-checks found data after a deadline, 0 item-checks found an over-deletion, and 0 of 400 worlds failed.
- **Planted bugs, and what each one teaches:**
  - **`NO_TOMBSTONE`** (356 worlds): the CDC consumer and the warehouse loader don't drop tombstoned users. A 30-day backfill from the raw log reloaded deleted users into the warehouse (19,365 user-checks).
  - **`NO_REAPPLY_AFTER_RESTORE`** (135 worlds): a restore from an older snapshot brought users back to the primary (699), into threads (1,170), and through reads into the cache (733).
  - **`CASCADE_SHARED`** (400): 292,163 item-checks over-deleted. These were other people's messages and threads.
  - **`ACK_ON_SEND`** (400): a failed attempt counted as done. Data was left in every store type: media 11,468, warehouse 9,033, search 6,281 and more.
  - **`IGNORE_HOLD`** (143) deleted held users' data (21,945 item-checks). **`IGNORE_CANCEL`** (262) deleted people who had changed their mind (313,418). Both are irreversible and are the over-deletion the separate truth catches.
  - **`KEEP_KEYS`** (400): exports stayed readable after the deadline (19,239). Deleting the live data isn't enough when a 35-day export holds a copy.
  - **`MEDIA_VIA_PRIMARY`** (400): orphaned photos (33,935), from the order dependency described in section 8.

## 10. Deep dive: resurrection: tombstones, replays and restores
- **Where deleted data comes back from:**
  - Events already in a queue when the deletion ran.
  - A consumer whose offset is reset.
  - A backfill or re-run of a batch job.
  - A restore of a database or index from a snapshot.
  - A replica that was offline.
  - A mobile client syncing its local copy.
  - A cache refilled from a store that hasn't been cleaned yet.
- **The tombstone is the single guard.** It is written before any store task and checked at every entry point: the write API, CDC consumers, batch loaders, backfills and sync endpoints. It is a small table replicated everywhere, plus a Bloom filter for hot paths. A Bloom "maybe" falls through to an exact lookup, so a false positive costs latency, never data.
- **Restores:** the restore runbook ends with "re-apply erasures": run the deletion handler for every subject tombstoned since the snapshot was taken (or simply all tombstones, which is idempotent) **before** the store takes traffic.
- **How long to keep tombstones:** at least as long as anything older could come back, which is the longest of backup retention, event-log retention and offline-client lifetime. Keeping them 3 years costs 576 MB, so keep them.

## 11. Deep dive: backups, crypto-shredding and the costs, timed
> **In one line:** you can't edit an immutable backup, but you can make one user's part of it unreadable by deleting that user's key; the Java costs of the pieces are small.
>
> **Picture:** a bank vault full of locked boxes you may not open or move. To make one customer's box useless forever, you melt their key.

```java
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public class EraseBench {                                                        // System Design Day 99, timed: the tombstone check, crypto-shredding cost, and finding a user's rows
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static volatile long sink;
    static long mix(long z) { z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL; z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L; return z ^ (z >>> 33); }

    public static void main(String[] a) throws Exception {
        // 1. the write-path check: is this user id tombstoned? 4M tombstones, 10M lookups of live users (all misses) and 1M of tombstoned ones
        int n = 4_000_000; Random r = new Random(99);
        long[] tomb = new long[n]; for (int i = 0; i < n; i++) tomb[i] = r.nextLong() & Long.MAX_VALUE;
        long[] live = new long[10_000_000]; for (int i = 0; i < live.length; i++) live[i] = (r.nextLong() & Long.MAX_VALUE) | 1L << 62;   // disjoint from most tombstones by construction? checked below
        long m0 = used(); HashSet<Long> set = new HashSet<>(); for (long x : tomb) set.add(x); long m1 = used();
        long[] sorted = tomb.clone(); Arrays.sort(sorted);
        int bitsPer = 15, k = 10; long m = (long) n * bitsPer; long[] bloom = new long[(int) ((m + 63) / 64)];
        for (long x : tomb) { long h1 = mix(x), h2 = mix(h1) | 1; for (int j = 0; j < k; j++) { long b = Long.remainderUnsigned(h1 + j * h2, m); bloom[(int) (b >>> 6)] |= 1L << b; } }
        int trulyLive = 0; for (long x : live) if (!set.contains(x)) trulyLive++;
        int fp = 0; for (long x : live) if (!set.contains(x) && inBloom(bloom, m, k, x)) fp++;
        int bsHits = 0; for (int i = 0; i < 1_000_000; i++) if (Arrays.binarySearch(sorted, tomb[i]) >= 0) bsHits++;
        System.out.printf("4,000,000 tombstones; %,d of 10,000,000 live ids not tombstoned; Bloom (15 bits/id, k = 10) false positives %,d (%.3f%%); binary search finds %,d of 1,000,000 tombstoned%n",
            trulyLive, fp, 100.0 * fp / trulyLive, bsHits);
        System.out.printf("memory: sorted long[] %,d MB, Bloom filter %.1f MB, HashSet<Long> %,d MB measured (%d bytes per id)%n", n * 8 / 1_000_000, bloom.length * 8.0 / 1_000_000, (m1 - m0) / 1_000_000, (m1 - m0) / n);
        for (int w = 0; w < 2; w++) { lookSet(set, live); lookSorted(sorted, live); lookBloom(bloom, m, k, live); }
        double tSet = best(3, () -> sink = lookSet(set, live)), tSort = best(3, () -> sink = lookSorted(sorted, live)), tBloom = best(3, () -> sink = lookBloom(bloom, m, k, live));
        System.out.printf("10M lookups: HashSet<Long> %.0f ms (%.0f ns each), sorted long[] + binarySearch %.0f ms (%.0f ns), Bloom filter %.0f ms (%.0f ns)%n",
            tSet, tSet * 1e6 / live.length, tSort, tSort * 1e6 / live.length, tBloom, tBloom * 1e6 / live.length);

        // 2. crypto-shredding: AES-GCM per-user keys over 1 KB records
        int recs = 100_000; byte[] rec = new byte[1024]; r.nextBytes(rec);
        KeyGenerator kg = KeyGenerator.getInstance("AES"); kg.init(256, new java.security.SecureRandom(new byte[]{9}));
        SecretKey[] keys = new SecretKey[1000]; for (int i = 0; i < keys.length; i++) keys[i] = kg.generateKey();
        byte[][] ivs = new byte[recs][12]; for (int i = 0; i < recs; i++) { long v = mix(i); for (int j = 0; j < 8; j++) ivs[i][j] = (byte) (v >>> (8 * j)); ivs[i][8] = (byte) i; }
        Cipher reuse = Cipher.getInstance("AES/GCM/NoPadding");
        byte[][] ct = new byte[recs][];
        for (int i = 0; i < recs; i++) { reuse.init(Cipher.ENCRYPT_MODE, keys[i % keys.length], new GCMParameterSpec(128, ivs[i])); ct[i] = reuse.doFinal(rec); }
        for (int w = 0; w < 2; w++) { encReuse(reuse, keys, ivs, rec, 20_000); encNew(keys, ivs, rec, 20_000); }
        double te = best(3, () -> sink = encReuse(reuse, keys, ivs, rec, recs)), tn = best(3, () -> sink = encNew(keys, ivs, rec, recs));
        double td = best(3, () -> sink = dec(reuse, keys, ivs, ct, recs));
        System.out.printf("AES-256-GCM, 100,000 records of 1 KB, 1,000 user keys: encrypt %.0f ms (%,.0f MB/s) reusing one Cipher, %.0f ms with Cipher.getInstance per record; decrypt %.0f ms%n",
            te, recs * 1024 / 1e3 / te, tn, td);
        SecretKey wrong = kg.generateKey(); int refused = 0;
        for (int i = 0; i < 1000; i++) { try { reuse.init(Cipher.DECRYPT_MODE, wrong, new GCMParameterSpec(128, ivs[i])); reuse.doFinal(ct[i]); } catch (AEADBadTagException e) { refused++; } }
        System.out.printf("after shredding: decrypting 1,000 records with any other key: %,d refused (AEADBadTagException)%n", refused);

        // 3. finding one user's rows: 5M rows, a heavy user with 500,000 of them
        int rows = 5_000_000; long[] owner = new long[rows]; for (int i = 0; i < rows; i++) owner[i] = i % 10 == 0 ? 7 : 8 + r.nextInt(1_000_000);
        long[] byOwner = new long[rows]; for (int i = 0; i < rows; i++) byOwner[i] = owner[i] << 23 | i;   // a secondary index: (owner, row) sorted
        Arrays.sort(byOwner);
        for (int w = 0; w < 3; w++) { scan(owner, 7); range(byOwner, 7); scan(owner, 123_456); range(byOwner, 123_456); }
        double ts = best(5, () -> sink = scan(owner, 7)), tr = best(5, () -> sink = range(byOwner, 7));
        double ts2 = best(5, () -> sink = scan(owner, 123_456)), tr2 = best(5, () -> sink = range(byOwner, 123_456));
        System.out.printf("heavy user: full scan %.2f ms vs index range %.4f ms (both find %,d rows); typical user: scan %.2f ms vs index %.4f ms (both find %d)%n",
            ts, tr, scan(owner, 7), ts2, tr2, scan(owner, 123_456));
        if (scan(owner, 7) != range(byOwner, 7) || scan(owner, 123_456) != range(byOwner, 123_456)) throw new AssertionError();
        sink = set.size();
    }
    static long used() { for (int i = 0; i < 3; i++) System.gc(); Runtime rt = Runtime.getRuntime(); return rt.totalMemory() - rt.freeMemory(); }
    static boolean inBloom(long[] bloom, long m, int k, long x) { long h1 = mix(x), h2 = mix(h1) | 1; for (int j = 0; j < k; j++) { long b = Long.remainderUnsigned(h1 + j * h2, m); if ((bloom[(int) (b >>> 6)] & 1L << b) == 0) return false; } return true; }
    static long lookSet(HashSet<Long> s, long[] q) { long c = 0; for (long x : q) if (s.contains(x)) c++; return c; }
    static long lookSorted(long[] s, long[] q) { long c = 0; for (long x : q) if (Arrays.binarySearch(s, x) >= 0) c++; return c; }
    static long lookBloom(long[] b, long m, int k, long[] q) { long c = 0; for (long x : q) if (inBloom(b, m, k, x)) c++; return c; }
    static long encReuse(Cipher c, SecretKey[] keys, byte[][] ivs, byte[] rec, int n) { long s = 0; try { for (int i = 0; i < n; i++) { c.init(Cipher.ENCRYPT_MODE, keys[i % keys.length], new GCMParameterSpec(128, ivs[i])); s += c.doFinal(rec).length; } } catch (Exception e) { throw new RuntimeException(e); } return s; }
    static long encNew(SecretKey[] keys, byte[][] ivs, byte[] rec, int n) { long s = 0; try { for (int i = 0; i < n; i++) { Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, keys[i % keys.length], new GCMParameterSpec(128, ivs[i])); s += c.doFinal(rec).length; } } catch (Exception e) { throw new RuntimeException(e); } return s; }
    static long dec(Cipher c, SecretKey[] keys, byte[][] ivs, byte[][] ct, int n) { long s = 0; try { for (int i = 0; i < n; i++) { c.init(Cipher.DECRYPT_MODE, keys[i % keys.length], new GCMParameterSpec(128, ivs[i])); s += c.doFinal(ct[i]).length; } } catch (Exception e) { throw new RuntimeException(e); } return s; }
    static long scan(long[] owner, long u) { long c = 0; for (long o : owner) if (o == u) c++; return c; }
    static long range(long[] idx, long u) { int lo = lower(idx, u << 23), hi = lower(idx, (u + 1) << 23); return hi - lo; }
    static int lower(long[] a, long key) { int lo = 0, hi = a.length; while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] < key) lo = mid + 1; else hi = mid; } return lo; }
}
```

Real output (JDK 21):

```text
4,000,000 tombstones; 10,000,000 of 10,000,000 live ids not tombstoned; Bloom (15 bits/id, k = 10) false positives 7,437 (0.074%); binary search finds 1,000,000 of 1,000,000 tombstoned
memory: sorted long[] 32 MB, Bloom filter 7.5 MB, HashSet<Long> 259 MB measured (64 bytes per id)
10M lookups: HashSet<Long> 360 ms (36 ns each), sorted long[] + binarySearch 2216 ms (222 ns), Bloom filter 380 ms (38 ns)
AES-256-GCM, 100,000 records of 1 KB, 1,000 user keys: encrypt 79 ms (1,290 MB/s) reusing one Cipher, 194 ms with Cipher.getInstance per record; decrypt 99 ms
after shredding: decrypting 1,000 records with any other key: 1,000 refused (AEADBadTagException)
heavy user: full scan 1.55 ms vs index range 0.0010 ms (both find 500,000 rows); typical user: scan 1.54 ms vs index 0.0010 ms (both find 3)
```

- **The write-path check:**
  - 10 million lookups against 4 million tombstones took 360–396 ms (36–40 ns each) with a `HashSet<Long>`, using 259 MB (64 bytes per id, measured).
  - The Bloom filter took 360–394 ms (36–39 ns) in 7.5 MB, with 7,437 false positives in 10 million (0.074%, under the 0.1% target).
  - Binary search over a 32 MB sorted `long[]` took 2,126–2,258 ms (213–226 ns): about 22 dependent cache misses per lookup.
  - **Which to use:** ship the Bloom filter to every process, and keep the exact table in a store for the rare "maybe".
- **Crypto-shredding cost:**
  - AES-256-GCM over 1 KB records encrypted at 1,290–1,418 MB/s (72–79 ms for 100,000 records, re-initialising the cipher with each record's key and IV) and decrypted in 93–100 ms.
  - Calling `Cipher.getInstance` per record took 181–206 ms: create the `Cipher` once per thread and re-`init` it.
  - With the key gone, all 1,000 decryptions with another key failed with `AEADBadTagException`. GCM authenticates, so a wrong key is detected, not turned into garbage.
- **Finding a user's rows:**
  - A full scan of 5 million rows took 1.53–1.79 ms per user, whether the user is heavy or typical.
  - An index on owner took 0.0010–0.0012 ms for the heavy user and 0.0010–0.0011 ms for a typical one, just to locate the rows (deleting 500,000 rows still takes time under the budget).
  - At 33,000 requests a day against 40 stores, scanning is out of the question at real table sizes. Every store needs an owner index.
- **Crypto-shredding's catches:**
  - Every read needs the user's key: a key service, caches, about 50,000 misses a second at a 99% hit rate.
  - Analytics on encrypted columns is awkward.
  - Losing the key service is an outage.
  - That's why many companies use it only for backups and exports (where the alternative is impossible) and use plain deletes for live stores.

## 12. Deep dive: shared data, legal holds and the grace period
- **Shared data:** group threads, comments on others' posts, tagged photos, payments with a counterparty. The rule comes from the product and legal teams, and the system enforces it:
  - Delete the user's own contributions (or pseudonymise them).
  - Keep the other party's records (a merchant's ledger needs the payment, minus the personal fields).
  - Never cascade through a shared node.
- **Legal holds:** they are scoped by category (payments, messages) and by case. A held category waits; everything else proceeds on time. When a hold is released, deletion runs right away, against a new deadline (16 days here). In the simulation, `IGNORE_HOLD` deleted data in 143 worlds that the law required to keep.
- **The grace period:** the account is deactivated at once (no new data, so TTLs work), and execution waits 14 days. A cancel must be checked at execution time, not only when it arrives, because a cancel and the executor can race. In the simulation, `IGNORE_CANCEL` deleted 313,418 item-checks of data belonging to people who had come back.
- **After execution there is no undo.** Some systems keep a short-lived, encrypted "restoration log" to recover from a deletion **bug**, Meta's DELF among them as I know it. It must be erased on the same deadline.

## 13. Failures
| Failure | What happens | Mitigation |
|---|---|---|
| A store is down for days | Its tasks retry with capped backoff (24 h) | Enough window slack; escalate at "deadline − 3 days"; worst case in the sim 103 h, 11.7 days slack |
| A handler fails halfway through a heavy user | Some rows deleted, some not | Idempotent, resumable chunks (`remaining`, resume token); retry continues |
| The orchestrator crashes | Tasks in flight are lost from memory | State in `store_task`; the poller resumes; handlers idempotent |
| A late or replayed event, or a backfill | Deleted data reappears downstream | Tombstone checks in every consumer and loader (`NO_TOMBSTONE`) |
| A database restored from a snapshot | Deleted users reappear | Re-apply all tombstones before serving (`NO_REAPPLY_AFTER_RESTORE`) |
| The tombstone table is unavailable | Write paths can't check | Bloom filter cached locally; fail closed for writes of tombstoned users in the filter |
| A new store launched without registering | Its data is never deleted | Privacy review gate; scanners for unregistered personal-data columns |
| The key service loses a key early | Live data becomes unreadable for a user who isn't deleted | Delete keys only after all tasks are done; back up the key service; delete keys in batches with checks |
| A deletion bug over-deletes | Irreversible loss for innocent users | Dry runs and canaries for handler changes; shared-node guards; short-lived restoration logs; the separate-truth tests from section 9 |
| A request floods in (10× for a week) | Backlog grows | Queue plus per-store budgets; the window absorbs it; add capacity for heavy users |

## 14. Java built-ins used today, explained
| API | Used for | Cost |
|---|---|---|
| `HashSet<Long>` / `HashMap<Long, V>` | Tombstones and stores in the sim; exact membership | O(1) average; about 64 bytes per `Long` entry here (node + boxed key + table) |
| `Arrays.sort(long[])` / `Arrays.binarySearch(long[], key)` | A compact sorted tombstone table; an owner index as sorted `(owner << 23 \| row)` keys | O(n log n) / O(log n), 8 bytes per id, cache misses per probe |
| `long[]` bitset with `1L << b` | The Bloom filter | O(k) per lookup, `bits / 8` bytes |
| `Long.remainderUnsigned` | Maps a 64-bit hash to a bit index without a negative result | O(1) |
| `javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")` | Per-user encryption for crypto-shredding | Costly to create; create once per thread, `init` per record |
| `KeyGenerator.getInstance("AES").init(256)` | Generate a user's data key | O(1); real systems wrap it with a master key in a KMS |
| `GCMParameterSpec(128, iv)` | 128-bit tag, 12-byte IV, **unique per key and message** | O(1); reusing an IV with the same key breaks GCM |
| `AEADBadTagException` | What decrypting with the wrong (or a shredded and replaced) key throws | Detected, not garbage |
| `ArrayDeque` | The raw event log with retention (poll from the head) | O(1) at both ends |
| `record` | Immutable items, events and tasks in the sim | No boilerplate |
| `Random(seed)` | Deterministic worlds | O(1) |

## 15. Common mistakes
1. **"Each service exposes DELETE, so we're done."** Asynchronous copies, backfills and restores bring the data back. You need tombstones and re-apply-after-restore.
2. **Marking a store done when the request was sent** (`ACK_ON_SEND`). Mark it only on a confirmed `remaining: 0`.
3. **Cascading through shared objects.** Other users lose their data, irreversibly (`CASCADE_SHARED`).
4. **Finding data through another store's mapping** (`MEDIA_VIA_PRIMARY`). Give every store its own owner column, or fix the order and accept the fragility.
5. **Forgetting backups** ("they expire eventually"). A 35-day backup outlives a 30-day deadline. Crypto-shred, or keep retention shorter than the deadline with re-apply on restore.
6. **Ignoring the grace-period race:** check cancellation at execution time.
7. **No legal-hold check:** deleting data you were obliged to keep is its own violation.
8. **Personal data in the audit log** (the email of the person who asked to be forgotten). Log a hashed id and counts.
9. **Unbounded deletes for heavy users:** one `DELETE ... WHERE user_id = ?` of 16 million rows locks tables and floods replication. Chunk it and rate-limit it.
10. **Relying on TTLs without stopping new data:** a TTL works only if the user stops producing data when the request arrives (deactivate the account).
11. **Tombstones that expire too early:** they must outlive every source of old data (backups, logs, offline clients).
12. **Testing deletion only on the happy path:** test with failures, outages, replays and restores, and with an independent truth, as section 9 does.

## 16. Every-corner checklist
- [ ] Every store with personal data is in the data map, with a deletion method (handler, TTL or crypto-shred).
- [ ] The tombstone is written and replicated before any store task, and is checked by write paths, CDC consumers, batch loaders, backfills and sync.
- [ ] Restores re-apply tombstones before serving.
- [ ] Handlers are idempotent and resumable, and rate-limited per store.
- [ ] "Done" means confirmed with `remaining: 0`; retries back off with a cap; there is an escalation before the deadline.
- [ ] Shared objects are ref-counted; only the user's own contributions go (or are pseudonymised).
- [ ] The grace period deactivates at once; cancellation is checked at execution.
- [ ] Legal holds are scoped by category; a release restarts execution with a deadline.
- [ ] Backups and exports: crypto-shredding, or retention shorter than the deadline. The key is deleted after all tasks are done.
- [ ] Logs and caches: the TTL plus the time from request to execution stays inside the deadline.
- [ ] The audit has no personal data; verification scans run after completion.
- [ ] Third-party processors are notified, with a contractual deadline.
- [ ] Tests include failures, outages, replays, restores and an independent truth.

## 17. Interview questions with answers
**Q1. How would you design account deletion for a large social network?**
- Requests come in through a verified API, wait out a grace period (deactivated, cancellable), then an orchestrator takes over.
- The orchestrator writes a tombstone, then fans out one task per registered store from the data map. Each handler is idempotent and chunked, and tasks retry with capped backoff and escalate before the deadline.
- When every store confirms, delete the user's key (crypto-shredding backups and exports), write the audit, and schedule verification scans.
- Guards against resurrection: tombstone checks in every consumer and loader, and re-applying tombstones after any restore.

**Q2. How do you delete someone from backups?**
You usually can't edit them: they are immutable, and editing defeats their purpose. There are two options:
- Keep backup retention shorter than the deadline and re-apply deletions whenever you restore.
- Crypto-shred: encrypt each user's data with their own key and delete the key, which makes every copy unreadable at once.

Long-lived backups and exports need the second.

**Q3. How do you make sure deleted data doesn't come back?**
A durable, replicated tombstone written before deletion starts, and checked everywhere data enters: the write APIs, CDC consumers, batch loaders, backfills, client sync and restores. Keep tombstones at least as long as any source of old data. In the simulation, removing the tombstone check let a backfill reload deleted users in 356 of 400 worlds.

**Q4. What about data shared with other users?**
Model ownership as a graph. Deep edges cascade (my posts and their photos), shallow edges unlink (my like on your post), and shared nodes are ref-counted (a group chat survives while any member remains). Delete or pseudonymise my contributions; never delete the shared object while others use it.

**Q5. How do you prove deletion?**
Per-request, per-store audit records (counts and times, keyed by a hashed id), confirmations of `remaining: 0`, verification scans that look up the deleted id in each store afterwards, and the data map showing every store's method. Auditors get the trail without the personal data.

**Q6. A store is down for three days; does the deadline slip?**
Not if the window has slack. Tasks retry with backoff capped at about a day, so they finish within a day of recovery. In the simulation the worst completion was 103 hours, with 11.7 days to spare. Escalate when any task gets within a few days of its deadline.

**Q7. How do you delete a user with 20 million rows without hurting production?**
- Chunk it (1,000 rows per transaction), pause between chunks, and respect a per-store budget (20,000 rows a second here, about 800 s for 16 million rows).
- Delete by an owner index, never by a scan.
- Make the handler resumable (`remaining`, resume token).
- Run during low traffic if needed.

The 16-day window makes this easy if you plan for it.

**Q8. Why a grace period, and what's tricky about it?**
People change their minds, and accounts get hijacked; a 14-day undo saves both cases. The tricky parts:
- Deactivate immediately, so no new data arrives and TTLs work.
- Check cancellation at execution time, because the cancel can race the executor.
- The legal clock may keep running during grace, so the deadline counts from the request.

**Q9. What is crypto-shredding, and what does it cost?**
Each user's data is encrypted with that user's key, and deleting the key erases every copy. Here AES-256-GCM ran at 1,290–1,418 MB/s per thread, so CPU is not the problem. The costs are operational:
- A key service on the read path (caching, misses, availability).
- Harder analytics.
- Strict IV discipline (never reuse an IV with the same key).

Many companies use it only for backups and exports.

**Q10. How do TTLs fit into deletion?**
A store whose data always expires before the deadline needs no handler. Raw logs kept 30 days, caches kept 24 hours: in the simulation the raw log never held a user's data after their deadline. The condition is that the user stops producing data at request time (deactivation), and that the TTL plus the time from request to execution stays inside the deadline.

**Q11. How do you keep the data map complete?**
Make registration part of launch: no personal-data store ships without an entry and a deletion method. Add lineage (derived tables inherit their sources' personal data), periodic scanners that find columns which look like user ids or emails, and ownership on every entry so someone answers for each store.

**Q12. What do you test, and how?**
Run deletions under failures, outages, replays, backfills and restores, and compare with a **separately computed truth** of what must be gone and what must remain. My first test computed the truth inside the code under test and missed two bugs. Plant bugs (no tombstone, cascade through shared data, ack-on-send) and make sure each one fails.

## 18. Scenario-based questions
**S1. Six months after a user was deleted, they find their old photos in a "memories" email.**
The memories job read from a warehouse table rebuilt by a backfill, or from a media store that never got the deletion. Steps:
1. Check the tombstone guard in that backfill.
2. Check the media handler finds photos by owner, not through the primary.
3. Run a verification scan for all tombstoned ids across stores.
4. Treat it as a privacy incident: notify and log it.

**S2. Engineering wants to restore yesterday's database snapshot after a bad migration.**
Allowed, but the runbook must re-apply every tombstone (deleted since the snapshot, or simply all of them) before traffic returns. Also check the search index and caches rebuilt from the restored data. In the simulation, skipping this brought users back in 135 of 400 worlds.

**S3. A celebrity with 40 million rows deletes their account.**
It takes the normal path. Handlers delete in chunks at their per-store budget (about 2,000 s for 40 million rows in one store at 20,000 a second) and resume across calls. The orchestrator tracks `remaining`. The rows of their posts' comments by other people are shared, so policy decides whether to pseudonymise or delete. Followers' feeds are cleaned through the feed store's handler.

**S4. The legal team places a hold on a user who is mid-deletion.**
Stop the tasks for the held categories and let the rest finish. Keep the tombstone: the user stays deactivated. When the hold is released, resume with a new deadline. Don't delete held data even if its task already started, which is why handlers check holds at each chunk.

**S5. Your security team wants the audit log to include the user's email "for traceability".**
That would keep personal data of the person who asked to be erased, which defeats the purpose. Use a keyed hash of the subject id (verifiable if they come back with the same id), request ids and counts.

**S6. A partner analytics vendor received the user's events last month.**
Your system's job is to forward an erasure request to every processor that received the data (the data map lists outbound flows), track their confirmation against the contract deadline, and stop sending tombstoned users' events, which the export job must check.

## 19. Practice tasks and quick revision
**Practice:** [day-99-practice-problems.md](day-99-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems (the deadline with holds, the ownership-graph cascade, a tombstone filter on a replayed stream, retries against the deadline, re-apply after restore, and a chunked deletion plan), each checked against an independent Python model.

**Tasks:**
1. Add a "pseudonymise instead of delete" policy for messages in shared threads to `EraseSim`, and a check that the remaining members still see the thread with "deleted user" messages.
2. Make the tombstone check a Bloom filter in the sim and count the false-positive exact lookups.
3. Add an offline mobile client that syncs a week-old copy of its user's posts, and show which guard stops it.
4. Change the export retention to 14 days and show that `KEEP_KEYS` stops failing. Then explain why the design still needs keys.
5. Draw the data map for a ride-sharing app: trips, payments (legal hold: tax), driver ratings (shared), GPS logs (TTL).

**Quick revision:**
- Request → grace (deactivate, cancellable) → tombstone → one task per store (idempotent, chunked, retried, confirmed) → delete the key → audit and verify.
- The deadline is one month under GDPR (extendable); legal holds pause only the held categories.
- Resurrection comes from queues, replays, backfills, restores and clients. The guards are tombstones everywhere and re-apply after restore.
- Backups: crypto-shred, or retention shorter than the deadline.
- Shared data: ref-count, never cascade. Find data by owner index, never through another store.
- Test with failures and an independent truth; a separate truth caught what the inline one missed.
