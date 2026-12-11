# System Design Weak Spots: Easily Confused Ideas

**What this is:** the system design ideas that beginners and interview candidates mix up. Each item has a one-line rule, a picture to remember it by, and a short example; numbers in the examples were computed, and the programs that produce them are in the day notes. Items are added as each day is written.

---

## 1. ⚠️ Average QPS vs peak QPS
> **In one line:** size the system for the peak, not the average; the average spreads a day's traffic evenly, which never happens.
>
> **Picture:** a restaurant that staffs for the average customer per hour, then drowns at 8 PM.

Example ([Day 1](../day-01-interview-approach-and-estimation.md), section 7): 1 billion photo views a day is about 11,574/s on average, but with a 3× peak it's about 34,722/s. A fleet sized for 11,574/s is overloaded every evening.

## 2. ⚠️ Per day vs per second, bytes vs bits
> **In one line:** divide daily counts by 86,400 (≈ 100,000) before comparing with server capacities, and multiply bytes by 8 before comparing with network links.
>
> **Picture:** a recipe in cups and a scale in grams: convert before you mix.

Example: 694 photo uploads per second × 500 KB = 347 MB/s, which is about 2.8 Gbps (×8), not 0.35 Gbps. And 100 million links × 500 bytes is 50 GB, not 50 MB.

## 3. ⚠️ Metadata vs blobs
> **In one line:** rows (ids, text, timestamps) go in a database; big files go in object storage behind a CDN, and the database keeps only their key.
>
> **Picture:** a library catalogue card vs the book on the shelf.

Example (Day 1, section 8): 20 million uploads a day is 20 GB/day of 1 KB metadata rows but 10 TB/day of 500 KB photos, 500× more. Putting the photos in the database would make every backup, replica and query slow.

## 4. ⚠️ A number vs a decision
> **In one line:** an estimate only earns its time when you say what it decides (one database or shards, cache or not, CDN or not).
>
> **Picture:** a thermometer reading is useless until someone decides whether to wear a coat.

Weak: "Bandwidth is 56 Gbps." Strong: "Peak image egress is about 56 Gbps, far beyond a few servers and expensive from one region, so images go through a CDN and the origin only sees misses."

## 5. ⚠️ Stateless server vs stateless system
> **In one line:** "stateless" means the web servers keep nothing between requests; the system still has state, it just lives in databases, caches and object storage built for it.
>
> **Picture:** cashiers who keep no private notebooks because every account is in the bank's central computer.

Example ([Day 2](../day-02-scalability-basics.md), section 4): with sessions in each server's memory, a user logged in on A looks logged out on B. Moving sessions to one shared store fixes it without sticky sessions.

## 6. ⚠️ Round robin vs least connections
> **In one line:** round robin shares requests equally; least connections shares *work* by looking at what each server is still busy with, so it protects you from slow servers and heavy requests.
>
> **Picture:** sending shoppers to tills in turn vs joining the shortest queue.

Example (Day 2, section 6): with one half-speed server among four, round robin gave it 25% of traffic and the mean latency reached about 36 seconds; least connections gave it 13.7% and the mean stayed at 22 ms.

## 7. ⚠️ Liveness vs readiness
> **In one line:** liveness asks "should this process be restarted?"; readiness asks "should it get traffic right now?"; putting a shared database check in readiness can remove every server at once.
>
> **Picture:** a cook who is alive (liveness) but waiting for a delivery (not ready); you don't fire him, you just don't send him orders.

Example (Day 2, section 9): a 30-second database slowdown fails every server's readiness check, the LB empties the pool (unless it fails open, like AWS ALB), and recovery takes 5 successful checks per server.

## 8. ⚠️ `hash mod N` vs consistent hashing
> **In one line:** with `hash mod N`, changing N moves almost every key; consistent hashing moves only about 1/N of them.
>
> **Picture:** seating by birthday mod the number of tables: add a table and nearly everyone moves.

Example (Day 2, section 10): from 4 to 5 servers, `hash mod N` moved 80.0% of 100,000 users; the minimum possible is 20%. Day 4 builds consistent hashing.

## 9. ⚠️ Invalidation vs eviction
> **In one line:** invalidation removes an entry because the source changed (correctness); eviction removes it because the cache is full (capacity).
>
> **Picture:** throwing out milk because it's gone off vs because the fridge is full.

Example ([Day 3](../day-03-caching.md)): delete-on-write and TTLs are invalidation; LRU and LFU are eviction. A cache with perfect eviction but no invalidation still serves wrong prices.

## 10. ⚠️ Delete on write vs update on write
> **In one line:** in cache-aside, delete the key after writing the database; updating it lets two concurrent writers leave the older value in the cache.
>
> **Picture:** crossing out an old phone number in your address book vs writing over it while someone else is also writing.

Example (Day 3, section 4): writers A (price 120) and B (price 130) update the database in order A then B, but their cache updates land B then A: the cache says 120 forever. With deletes, the next read loads 130.

## 11. ⚠️ Write-through vs write-back
> **In one line:** write-through puts every write in the database before returning; write-back returns after writing the cache and flushes later, so a crash loses unflushed writes.
>
> **Picture:** filing a letter immediately vs keeping a pile on the desk until 5 PM.

Example (Day 3, section 5): the same 8 writes cost 8 database writes with write-through and 4 with write-back, but the write-back cache crashed holding `b = 6` and `a = 9`, which were lost.

## 12. ⚠️ Cache stampede vs cache penetration vs cache avalanche
> **In one line:** stampede = one hot key expires and many miss together; penetration = keys that don't exist always miss; avalanche = many keys expire at once or the whole cache fails.
>
> **Picture:** one shelf emptying with a queue at it; customers asking for a product the shop never stocks; the whole shop closing at once.

Fixes: stampede → single flight, stale-while-revalidate, early refresh; penetration → negative caching, Bloom filter, validation; avalanche → TTL jitter, replicated caches, warm-up, protecting the database.

## 13. ⚠️ Replicas scale reads, not writes
> **In one line:** every replica applies every write, so adding replicas never raises write capacity and eventually leaves no room for reads.
>
> **Picture:** hiring more librarians doesn't help if every one of them must re-shelve every returned book.

Example (Day 4 practice A1): 10,000 queries/s per node minus 2,000 applied writes leaves 8,000 for reads. When writes outgrow one machine, shard (or reduce writes with batching).

## 14. ⚠️ Async replication silently loses confirmed writes on failover
> **In one line:** the client was told "saved", but the follower never received it; loss ≈ write rate × lag.
>
> **Picture:** a letter stamped "delivered" that never reached the branch that took over.

Example (Day 4, section 4): with 35 ms lag, the 3 writes confirmed in the last 35 ms before the crash were lost; semi-sync lost none for a 3 ms wait. Semi-sync means received and logged, not applied: the replica can still serve stale reads.

## 15. ⚠️ mod N vs consistent hashing, and why virtual nodes
> **In one line:** `hash mod N` moves about N/(N+1) of keys on a resize; a hash ring moves about 1/(N+1); without virtual nodes the ring is badly unbalanced.
>
> **Picture:** renumbering every house on the street vs one new house taking part of its neighbour's garden.

Example (Day 4, section 14): 4 → 5 servers moved 79.9% with mod N and 19.2% with a 100-vnode ring; one point per server gave 773 vs 69,622 keys.

## 16. ⚠️ Range partitioning with sequential keys = one hot shard
> **In one line:** timestamps or auto-increment ids all land in the last range, so one shard takes every write.
>
> **Picture:** a queue where everyone joins at the same end of a single counter.

Example (Day 4, section 8): the newest 1,000 orders went [0, 0, 0, 1000] by range vs about 250 each by hash. Fix: hash, or a compound key like (customer_id, created_at).

## 17. ⚠️ CAP is not "pick any two"
> **In one line:** partitions will happen, so the only real choice is consistency or availability *while* a partition lasts, and it can differ per operation.
>
> **Picture:** the phone line between branches is cut: each branch either closes its till or sells from its own ledger.

Example (Day 5, section 3): in CP mode the minority replica refused reads and writes; in AP mode both sides accepted and LWW later dropped the acknowledged write v1. Say "payments are CP, the feed is AP", not "the system is CA".

## 18. ⚠️ R + W > N is not linearizability
> **In one line:** overlapping quorums mean a read reaches the latest acknowledged write, but in-flight writes, sloppy quorums and LWW conflicts can still produce anomalies.
>
> **Picture:** checking two of three notebooks guarantees you see the newest finished entry, not that two people didn't write at once.

Example (Day 5, sections 6 and 8): the flip-flop history H4 (B sees 1, later C sees 0) is not linearizable yet can happen with quorum reads during a write; read repair before returning, or leader reads, fix it.

## 19. ⚠️ Last-write-wins drops writes, and skew picks the wrong winner
> **In one line:** LWW keeps one value by timestamp; concurrent writes vanish, and a fast clock can beat a write that really came later.
>
> **Picture:** whoever's watch runs fast wins every argument about who spoke last.

Example (Day 5, section 9): n1's clock ran 50 ms fast, so an email change made 20 ms later on n2 was DROPPED. Use LWW only where losing a concurrent update is fine; otherwise compare-and-set, version vectors or CRDTs.

## 20. ⚠️ Even-sized consensus groups
> **In one line:** a majority of 4 is 3, so 4 nodes tolerate one failure like 3 nodes do, but fail more often.
>
> **Picture:** adding a fourth committee member who can be absent without letting the committee survive more absences.

Example (Day 5, section 12): at 99% per node, 3 nodes give 99.970% and 4 nodes 99.941%; 5 nodes give 99.999%.

## 21. ⚠️ "Exactly-once" is at-least-once plus idempotency
> **In one line:** a consumer that crashes between processing and committing will repeat work, so design every consumer to make duplicates harmless.
>
> **Picture:** a cashier who stamps receipts "PAID" so the same one can't be paid twice.

Example (Day 6, sections 6–7): committing every 3 messages reprocessed messages 6 and 7 after a crash; a naive payment consumer charged Asha 230 instead of 130. Fix: a processed-id primary key in the same transaction, and idempotency keys on external calls.

## 22. ⚠️ Dual writes lose or invent events
> **In one line:** saving to the database and publishing to the broker as two steps can't be made safe in any order; use an outbox.
>
> **Picture:** posting a letter and updating the ledger separately, then fainting in between.

Example (Day 6, section 9): with a 1% crash chance, "DB then publish" lost 94 of 10,000 events and "publish then DB" invented 94 phantoms; the outbox had 0 of either and 115 harmless duplicates.

## 23. ⚠️ More consumers than partitions do nothing
> **In one line:** in a consumer group each partition has one reader, so parallelism is capped by the partition count; plan partitions with headroom.
>
> **Picture:** a fifth worker for four sorting lanes stands idle.

Example (Day 6, section 5): with 3 partitions, the 4th consumer was idle; with only 3 keys, one partition was empty and its consumer did nothing.

## 24. ⚠️ Poison messages and retry storms
> **In one line:** bounded retries with backoff and jitter, then a DLQ; retrying forever in place blocks every message behind the poison one.
>
> **Picture:** one parcel with no address holding up the whole conveyor belt.

Example (Day 6, section 11): bounded retries processed 997 of 1,000 and parked 3 poison messages; retrying forever stopped at message 120 with 879 messages stuck.

## 25. ⚠️ Fixed window vs sliding window
> **In one line:** a fixed window resets on the clock, so up to 2× the limit can pass around a boundary; a sliding log never lets more than the limit through in any window.
>
> **Picture:** a clicker reset exactly on the minute, so a crowd at 11:59:59 and another at 12:00:00 both get in.

Example (Day 7, section 9): on the same trace, the fixed window allowed 10 in one second at a limit of 5; the sliding log allowed at most 5.

## 26. ⚠️ Token bucket vs leaky bucket
> **In one line:** a token bucket allows bursts up to B and then the average rate R; a leaky bucket used as a queue delays requests so they leave at a perfectly smooth rate.
>
> **Picture:** a ticket tray you can empty all at once vs a funnel that drips one drop at a time.

Example (Day 7, sections 7–8): the leaky queue served requests at 0, 500, 1000 and 1500 ms and rejected the rest; with `nodelay` the same requests were accepted but served at once.

## 27. ⚠️ Non-atomic shared counters
> **In one line:** GET then SET from several servers lets them all see room; use an atomic INCR or a Lua script.
>
> **Picture:** two cashiers both reading "1 seat left" and both selling it.

Example (Day 7, section 10): 16 of 16 requests allowed with GET/SET at a limit of 10; exactly 10 with atomic INCR.

## 28. ⚠️ Rate limit vs concurrency limit
> **In one line:** requests in flight = rate × latency, so a slow backend fills up even when the rate is under the limit; cap concurrency too.
>
> **Picture:** the same number of customers per minute, but each one now sits for an hour.

Example (Day 7, section 13 and practice A3): 2,000/s at 50 ms means 100 in flight; at 3 s it means 6,000, against a pool of 500 threads.

## 29. ⚠️ Idempotent method vs idempotency key
> **In one line:** PUT and DELETE are idempotent by meaning; POST isn't, so a retried POST needs a client-generated key that the server stores and replays.
>
> **Picture:** writing your address on a form twice changes nothing; ordering a pizza twice brings two pizzas unless the shop recognises your order number.

Example (Day 8, section 4): with key k-7f3a the retry was replayed and only one charge happened; the same key with a different amount got 422.

## 30. ⚠️ Authentication vs authorization (401 vs 403/404)
> **In one line:** authentication proves who you are (fail: 401); authorization decides whether you may touch this object (fail: 403, or 404 to hide it); being logged in proves nothing about order 42.
>
> **Picture:** the hotel key card opens the front door, but should open only your own room.

Example (Day 8, section 14): the naive handler gave Asha Ben's order and another company's; the checked one returned 404 for both.

## 31. ⚠️ A JWT is signed, not encrypted
> **In one line:** anyone can base64-decode and read a JWT's claims; the signature only stops changes, and only if the server pins the algorithm and verifies before reading.
>
> **Picture:** a glass envelope with a wax seal.

Example (Day 8, section 11): changing role to admin broke the signature; an `alg: none` token was refused only because the header was pinned.

## 32. ⚠️ Offset pagination drifts
> **In one line:** offsets count positions, which shift when items are added or removed; cursors continue after a unique key and never repeat or skip.
>
> **Picture:** "skip the first 40 notices" on a board where new notices are pinned at the top.

Example (Day 8, section 5): after two new posts, the offset reader's page 2 was 8 7 6 (8 and 7 again); the cursor reader's was 6 5 4.

## 33. ⚠️ Averages and averaged percentiles
> **In one line:** the mean hides the slow tail, and averaging per-server p99s gives a number that isn't the fleet's p99; merge histogram buckets and compute percentiles from the merged counts.
>
> **Picture:** the average depth of a river is 1 metre, but you drown in the 3-metre hole.

Example (Day 9, section 3): mean 60.1 ms and p50 41 ms, but p99 1,050 ms; 20 of 1,000 requests took over 300 ms.

## 34. ⚠️ Retries multiply across layers
> **In one line:** retries at every layer multiply (attempts^layers); retry at one layer, with jitter and a budget, and propagate a deadline.
>
> **Picture:** three managers each telling their team "try three times", so the worker at the bottom gets 27 calls.

Example (Day 9, section 9): 1,000 rps became 27,000 at the bottom with nested retries, 1,331 with a 10% budget per layer; the worst wait was 54 s.

## 35. ⚠️ Liveness vs readiness
> **In one line:** liveness restarts a stuck process and must not check dependencies; readiness takes an instance out of rotation while it can't serve.
>
> **Picture:** a doctor's pulse check (alive?) vs asking whether the doctor is free to see a patient right now (ready?).

Example (Day 9, scenario 8): liveness probes that checked the database restarted every pod during a short database blip.

## 36. ⚠️ Naive threshold alerts vs burn-rate alerts
> **In one line:** "error rate above the SLO for 5 minutes" fires constantly on slow leaks and teaches people to ignore pages; burn-rate pairs page only when budget burns fast, and stop soon after recovery.
>
> **Picture:** a smoke alarm that rings for burnt toast vs one that rings for a real fire.

Example (Day 9, section 7): at 0.2% errors the naive rule fired on 5,758 of 5,760 minutes; the burn-rate rules raised one ticket after 36 hours with 10% of the budget spent.

## 37. ⚠️ 301 vs 302 (and 307/308)
> **In one line:** 301/308 are permanent and may be cached by browsers, so later clicks never reach you; 302/307 are temporary, so every click comes back (countable and editable).
>
> **Picture:** telling a friend your new address once vs asking them to call reception every visit.

Example (Day 10, section 11): with 301 only 3 of 15 clicks were counted and user 1 still landed on the old destination after an edit; with 302 all 15 were counted and the edit applied at once.

## 38. ⚠️ Truncated hashes collide early (the birthday problem)
> **In one line:** with n items in N slots, expect about n²/2N colliding pairs, which becomes large long before the space is full.
>
> **Picture:** in a room of 23 people, two probably share a birthday.

Example (Day 10, section 9): 20,000 URLs in 14.8 million 4-character codes gave 17 collisions (13.5 expected); 7 characters at 1 billion links → about 142,000.

## 39. ⚠️ Sequential ids are guessable
> **In one line:** counter codes come out in order, so anyone can walk through recent links; scramble with a reversible permutation or use random codes.
>
> **Picture:** raffle tickets numbered in order: hold 4dby and you can guess 4dbz.

Example (Day 10, section 9): ids 1,004,000–1,004,004 became 4dby, 4dbz, 4dbA… plainly, but 4wyhwOI, wle37d7, Y9TOHBw… after multiplying by a constant mod 62⁷.

## 40. ⚠️ Synchronous analytics on the hot path
> **In one line:** never make the user wait for a counter update; emit an event and aggregate in batches off the request path.
>
> **Picture:** the cloakroom clerk drops a tally mark in a box rather than updating the ledger while the customer waits.

Example (Day 10, section 13): 100,000 clicks became 21,200 batched counter writes with 10-second windows, and redirects never touched the counter store.

## 41. ⚠️ Rate limits vs billing quotas
> **In one line:** rate limits protect the system and may be a few percent off; quotas decide what customers pay and must be exact and durable, so they come from a separate usage pipeline.
>
> **Picture:** the turnstile that stops a crowd surging in vs the ticket office's ledger of sales.

Example (Day 11 practice, B1): a 5-second lag in the quota state lets 5,000 extra calls through at 1,000 requests per second, 0.5% of a 1-million quota, which is fine for the stop; the bill still comes from deduplicated events.

## 42. ⚠️ Fail open vs fail closed
> **In one line:** ordinary limits fail open (with a local fallback) so a limiter outage never becomes an API outage; security limits (logins, OTPs) fail closed or fall back to strict local limits.
>
> **Picture:** traffic lights that blink amber when the control centre goes dark, while the bank vault stays locked.

Example (Day 11, section 13): with Redis down, fail-open admitted 3,000/s against a limit of 1,000/s, fail-closed admitted 0, and a local fallback admitted 1,000/s with even traffic and 200/s when it was concentrated on 4 gateways.

## 43. ⚠️ Spend-as-you-go vs all-or-nothing across nested limits
> **In one line:** when a request must pass several limits, check them all first and spend from all only if all allow; spending from one before checking the next leaks tokens.
>
> **Picture:** a failed passport check shouldn't tear your boarding pass.

Example (Day 11, section 11): both versions admitted the same 8 of 12 requests, but the naive one left each user with 0 tokens instead of 1, because their last tokens were taken by requests the organisation limit rejected.

## 44. ⚠️ Bigger leases are not free
> **In one line:** leasing cuts calls to the central counter by the lease size, but tokens sitting on quiet gateways can't serve busy ones, so a client is rejected below its limit.
>
> **Picture:** a quiet junction hoarding green-light tokens while the busy one waits.

Example (Day 11, section 10): with a limit of 100, leases of 1 admitted 100 with 100 calls; leases of 25 needed only 4 calls but admitted 78, with 22 tokens stranded.

## 45. ⚠️ Timestamps vs sequence numbers for ordering
> **In one line:** clocks on different servers disagree, so timestamps (and time-based ids) can reorder messages; a per-conversation sequence number from one owner gives everyone the same order.
>
> **Picture:** letters stamped by different post offices' wall clocks vs one clerk numbering them as they arrive.

Example (Day 12, section 9): with server 2's clock 40 ms slow, sorting by Snowflake id showed "ben: yes!" before "asha: lunch?"; sequence numbers 1, 2, 3 kept the real order.

## 46. ⚠️ At-least-once delivery vs exactly-once display
> **In one line:** networks force retries, so delivery is at-least-once; users see each message once only because every receiver deduplicates by id.
>
> **Picture:** a registered letter resent until signed for, with the receiver binning a second copy whose number is already in the book.

Example (Day 12, section 10): with two lost acks and one lost send, 4 messages took 7 attempts; with deduplication 4 were stored, without it 6.

## 47. ⚠️ Fan-out on write for big groups
> **In one line:** copying each message into every member's inbox is fine for small groups and ruinous for big channels; use one log per channel and per-member cursors.
>
> **Picture:** photocopying a memo for five teammates vs pinning one copy on the school noticeboard.

Example (Day 12, section 12): one 300-byte message to 100,000 members is 100,000 inbox copies (30 MB) but a single log write.

## 48. ⚠️ Broadcasting presence
> **In one line:** sending every online/offline change to every contact multiplies traffic enormously; send changes only to people currently looking at that user.
>
> **Picture:** a porch light only the neighbours looking out of the window can see, instead of ringing every neighbour each time it changes.

Example (Day 12, section 14): 500 million users × 20 changes a day × 200 contacts is 23,148,148 events per second; only the 2% watching gets 462,963.

## 49. ⚠️ Fan-out on write vs fan-out on read
> **In one line:** push is cheap to read and expensive to write (cost grows with followers); pull is cheap to write and expensive to read (cost grows with followees); real feeds push for most authors and pull for the few huge ones.
>
> **Picture:** slipping articles into every subscriber's tray vs every reader visiting every columnist's desk.

Example (Day 13, section 8): pushing everything cost 720,197 inserts/s; pulling everything cost 179.3 lookups per feed load (6,224,537/s); the hybrid cost 488,715 inserts/s and 7.67 lookups per load.

## 50. ⚠️ Follower count alone doesn't decide push vs pull
> **In one line:** push beats pull whenever an author posts less often than their followers read; follower count matters mostly for fan-out delay and burst cost.
>
> **Picture:** printing a copy per subscriber is wasteful only if the columnist writes more often than subscribers read.

Example (Day 13 practice, A2): with 40% of followers active and 10 feed loads each a day, push is cheaper for any author posting under 4 times a day; the celebrity (10 posts a day) costs 200,000,000 inserts pushed vs 80,000,000 cached lookups pulled.

## 51. ⚠️ Offset paging over a ranked feed
> **In one line:** a ranked feed changes between page loads, so offsets repeat and skip posts; page through a stored snapshot of the session's ranking instead.
>
> **Picture:** reprinting the whole newspaper between page two and page three.

Example (Day 13, section 13): after two new posts and one score jump, page 2 by offset repeated all of page 1 (p9, p8, p7) and lost p6; the snapshot served p6, p5, p4.

## 52. ⚠️ Engagement-only ranking
> **In one line:** ranking only by predicted likes, replies and clicks promotes bait; strong negative weights for hides, mutes and reports are part of the score.
>
> **Picture:** an editor who picks whatever makes people shout loudest.

Example (Day 13, section 12): the rage-bait post had the highest reply and click predictions, but −74 × 0.05 and −369 × 0.004 gave it a score of −0.916, below the friend's photo (1.9541) and the old friend's update (2.747).

## 53. ⚠️ One queue for codes and campaigns
> **In one line:** a shared FIFO puts login codes behind every campaign message; give each priority its own queue and workers, and rate-limit the urgent lane.
>
> **Picture:** flyers queued in front of an urgent telegram.

Example (Day 14, section 11): with 100,000 campaign messages ahead at 1,000/s, a code arriving at 5 s waited 95,001 ms in FIFO and 1 ms in its own lane; the campaign finished only 3 ms later.

## 54. ⚠️ Quiet hours in server time
> **In one line:** quiet hours and "send at 10 AM" mean the user's own clock, from a stored time-zone name; the window can cross midnight, and its end minute is not quiet.
>
> **Picture:** ringing every doorbell in the world at the head office's 9 AM.

Example (Day 14, section 8): a marketing push at 18:00 UTC is 23:30 for Asha in India, so it was held until 08:00 local; an event at exactly 08:00 local is sent (Day 14 practice, C1).

## 55. ⚠️ Retrying the wrong failures
> **In one line:** never retry permanent failures (bad number, 410 Unregistered: delete the token); retry temporary ones with back-off and jitter, and let a circuit breaker move traffic to a backup provider.
>
> **Picture:** knocking forever on a demolished house, but giving up at the first closed depot door.

Example (Day 14, section 12): message 2's invalid number failed once with no retry; three 503s in a row opened the breaker at t = 12 until 42, six messages went through B, and a probe at t = 45 closed it.

## 56. ⚠️ Forgetting SMS is billed per part
> **In one line:** SMS costs per 160-character GSM-7 part (153 when split); one emoji makes the whole text Unicode (70, or 67 per part) and can double the bill.
>
> **Picture:** a taxi that charges by the seat, and an emoji takes the whole back row.

Example (Day 14 practice, A1): 30 million codes a day at $0.008 per part cost $87,600,000 a year plain and $175,200,000 with an emoji; moving 60% to push saves $144,000 a day.

## 57. ⚠️ An edit costs every block it touches
> **In one line:** with fixed blocks, a change uploads each block it overlaps (a word across a boundary is two blocks), and an insertion shifts every later boundary unless chunking is content-defined.
>
> **Picture:** one changed word on the fold between two pages means reprinting both pages.

Example (Day 15, sections 8 and 9): changing "fell" to "rose" touched blocks 5 and 6, uploading 16 of 49 bytes; inserting "Draft. " at the front made all 9 fixed blocks new but only 1 content-defined chunk.

## 58. ⚠️ Last writer wins on files
> **In one line:** commits must carry the base revision; the server accepts only if it's still the latest, and keeps late edits as conflicted copies; same content is a no-op and stale deletes are rejected.
>
> **Picture:** the archivist staples the second edited copy beside the first instead of shredding it.

Example (Day 15, section 12): the laptop's offline edit C from rev 5 arrived after the phone's rev 6 and became "plan (laptop's conflicted copy).txt"; the phone's delete based on rev 6 was rejected because rev 7 existed.

## 59. ⚠️ Prefix matching paths without the boundary
> **In one line:** a permission on `/team` covers `/team` and `/team/...`, never `/teamwork`; test equality or prefix plus `/`.
>
> **Picture:** a key to room 12 that also opens room 120.

Example (Day 15 practice, C5): Ben, editor on `/team`, got DENY(0) on `/teamwork/x`; the planted bug using a plain prefix test was caught.

## 60. ⚠️ Three copies of cold exabytes
> **In one line:** erasure coding stores data at (k + m) ÷ k overhead and survives m losses, far cheaper than 3 copies; keep only hot data replicated.
>
> **Picture:** six chapter parts plus three clever summaries instead of three photocopies.

Example (Day 15, section 14): 4 EB at $5 per TB-month cost $60,000,000 a month with 3 copies and $30,000,000 with RS(6,3), which also survives 3 lost pieces instead of 2: $360,000,000 a year saved.

## 61. ⚠️ Stopping a ring search at the first ring with enough drivers
> **In one line:** after ring k you may stop only if the n-th best distance is ≤ k × cell size; otherwise a closer driver can still hide in ring k + 1.
>
> **Picture:** finding three taxis on nearby blocks doesn't mean there isn't a closer one just across the block boundary.

Example (Day 16, section 8): after ring 1 the best three were C, B and E (2.20 km); ring 2 held D at 1.15 km, so the correct answer was C, B, D.

## 62. ⚠️ Straight-line distance for matching
> **In one line:** rank candidates by road ETA; straight-line distance is only the first filter.
>
> **Picture:** the taxi across the river looks closest on the map.

Example (Day 16, section 14): driver X, 0.4 km away across the river, needed 15 minutes via the bridge; driver Y, 1.5 km away, needed 4.

## 63. ⚠️ Trusting arrival order of location updates
> **In one line:** keep the reading with the newest reading time and ignore older or equal ones that arrive late.
>
> **Picture:** a delayed postcard from yesterday shouldn't move the pin back.

Example (Day 16, section 11): d1's reading from t = 13 arrived at t = 16 after its reading from t = 15 and was ignored, so d1 stayed in c6.

## 64. ⚠️ Greedy first-come matching at busy times
> **In one line:** assigning each request its nearest driver immediately can strand later riders; batch for a second or two and minimise total (and worst) wait.
>
> **Picture:** sending the closest taxi to the first caller leaves the third caller with a taxi from across town.

Example (Day 16, section 10): greedy totalled 15 minutes with a worst wait of 8; the batch gave R1 its second choice and totalled 11 with a worst wait of 5.

## 65. ⚠️ Retrying a charge without an idempotency key
> **In one line:** a retry after a timeout can create a second charge; send the same idempotency key to your API and to the PSP so every retry returns the first result.
>
> **Picture:** swiping the card again because the machine was slow, and finding two charges on the statement.

Example (Day 17, section 9): the naive retry charged the customer 2 times; with the same key, the retry returned ch_1 and the customer was charged once.

## 66. ⚠️ Treating a timeout as a failure
> **In one line:** a timeout means "unknown", not "failed"; mark the payment processing and resolve it with a status query or a keyed retry before telling the user anything.
>
> **Picture:** the courier didn't call back, which doesn't mean the parcel wasn't delivered.

Example (Day 17, section 12): ch_9 appeared in the PSP's settlement file but not in our records, which is the trace a timed-out, never-resolved payment leaves.

## 67. ⚠️ Floating point and unallocated cents
> **In one line:** use integers in minor units, and when splitting give the leftover cents to the largest remainders so parts always add up.
>
> **Picture:** three friends splitting a dollar must decide on purpose who gets the extra cent.

Example (Day 17, section 14): ten 0.10 doubles summed to 0.9999999999999999; $100.00 three ways is 3334, 3333, 3333.

## 68. ⚠️ Letting late webhooks move a payment backwards
> **In one line:** deduplicate by event id and apply only forward moves by state rank; a sideways move (failed after succeeded) is ignored too.
>
> **Picture:** an old letter arriving late must not undo a newer one.

Example (Day 17, section 13): processing arrived after succeeded and was ignored; failed arrived after refunded and was ignored; the final state was refunded.

## 69. ⚠️ Collecting completions at query time
> **In one line:** cache the top-k at every trie node at build time; walking a whole subtree per keystroke is far too slow for one-letter prefixes.
>
> **Picture:** opening every drawer below instead of reading the card on the front.

Example (Day 18, section 8): the node for "ca" holds car, cat, career, built from its children's cards, so the lookup is 2 steps.

## 70. ⚠️ Ranking by all-time counts
> **In one line:** use decayed scores with a half-life so recent interest wins, and count distinct users, not clicks.
>
> **Picture:** last year's favourite question shouldn't drown out tonight's.

Example (Day 18, section 10): raw totals put "weather" first (2,400 vs 1,800); with a 3-hour half-life "final score" leads 1,454.2 to 482.8.

## 71. ⚠️ Sharding prefixes by the alphabet
> **In one line:** first letters are uneven; cut ranges by measured traffic, or skip sharding when a full copy fits in memory.
>
> **Picture:** the librarian with "s" is swamped while the one with "u–z" waits.

Example (Day 18, section 12): equal letter ranges gave 37, 24, 34 and 11; traffic cuts gave 26, 25, 27 and 28.

## 72. ⚠️ A request per keystroke and stale replies
> **In one line:** debounce, cache by prefix, and drop replies that don't match the current text.
>
> **Picture:** shouting every letter at the librarian, then acting on an answer to an old question.

Example (Day 18, section 13): 9 keystrokes became 2 requests and 1 cache hit with a 150 ms debounce.

## 73. ⚠️ Leases without fencing tokens
> **In one line:** a worker can stall past its lease and wake up still believing it owns the run; give each lease a higher token and reject writes with old tokens where the effect happens.
>
> **Picture:** a porter returns with an old slip after the parcel was reassigned; the office refuses old slip numbers.

Example (Day 19, section 10): A's heartbeat and completion at t = 60 and 61 carried token 1 after B took over with token 2, and both were rejected.

## 74. ⚠️ Catching up every missed run
> **In one line:** after an outage, choose per job: catch up (rate-limited), run only the latest, or skip anything older than a deadline.
>
> **Picture:** reopening after a power cut and running every journey you missed at once.

Example (Day 19, section 11): an every-minute job missed 112 runs between 08:29 and 10:21; run-latest started 1, catch-up would start all 112.

## 75. ⚠️ Next fire time computed from "now"
> **In one line:** compute the next run from the scheduled time, in the job's time zone, so slow runs don't shift the schedule.
>
> **Picture:** writing the next departure as "10 minutes after this train actually left" makes the timetable drift.

Example (Day 19, section 8): `*/15` asked at 23:40 gives 23:45, 00:00 and 00:15 regardless of when the previous run finished.

## 76. ⚠️ Thinking a scheduler can run jobs exactly once
> **In one line:** delivery is at least once; make effects once with a unique run key (job, scheduled time) used as the idempotency key downstream.
>
> **Picture:** two clerks write the same slip, but the slip book refuses the second number.

Example (Day 19, section 14): naive handling created 4 runs and 4 effects; with run keys it was 3 and 3.

## 77. ⚠️ One crawl queue for every host
> **In one line:** keep one queue per host and a heap of next-allowed times, so politeness to a big site never blocks the others; apply limits per domain and IP too.
>
> **Picture:** a waiting room where each family has its own line, so one family of nine doesn't hold up everyone.

Example (Mock 1, Round 4): 6 URLs from host a, then 3 from b and 3 from c, at one request per host per second: one FIFO finished at 9 s with c1 fetched at 7 s; per-host queues finished at 5 s.

## 78. ⚠️ Treating a robots.txt error as "no rules"
> **In one line:** if robots.txt is unreachable because of server errors (5xx), RFC 9309 says assume complete disallow; the longest matching rule wins, and allow wins a tie.
>
> **Picture:** a shop with its door sign unreadable: you don't walk into the stockroom, you come back later.

Example (Mock 1, Round 5): `/shop/public/list` allowed by `Allow: /shop/public` despite `Disallow: /shop`; `/tmp/x` allowed on a tie; `/blog` refused while robots.txt returned 503.

## 79. ⚠️ Capturing payment before the seat is confirmed
> **In one line:** hold (conditional), authorise, sell (conditional, hold still yours and unexpired), then capture; void the authorisation if the sale fails.
>
> **Picture:** a cloakroom takes your coat only after checking the hook is free, and gives your money back if it isn't.

Example (Mock 3, Round 4): Ann's hold expired at minute 10, Cara held A5 at minute 11, and Ann's payment at minute 12 was refused by the sell condition; the seat was sold to Cara only.

## 80. ⚠️ Averaging averages (and adding unbounded labels)
> **In one line:** keep sum and count (and histogram buckets) and divide at query time; never put user ids or request ids in metric labels, because series = product of label values.
>
> **Picture:** averaging a full bus and an empty taxi as if they carried the same number of people.

Example (Mock 4, Round 4): 100 ms over 900 requests and 400 ms over 100 requests: the average of averages says 250 ms, the true average is 130 ms; adding `user_id` turned 400,000 series into 400 billion.
