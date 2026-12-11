# Cloud and DevOps Weak Spots

**What this is:** the ideas that are easiest to mix up or get wrong, one per entry: a rule in one line, a picture to remember it by, and an example from the notes. Read them before an interview; add your own misses at the end.

---

## 1. ⚠️ Folder r vs x
> **In one line:** `r` on a folder lets you list names; `x` lets you enter it and reach the files inside; a service needs `x` on every folder in the path.
>
> **Picture:** reading the list of names on a door versus having the key to walk in.

Example ([Day 1](../day-01-linux-essentials.md), section 3): `chmod u=rwx,g=rx,o= app` gives 750: the group can list and enter, others can't even list.

## 2. ⚠️ SIGTERM vs SIGKILL
> **In one line:** SIGTERM (15) asks and can be handled (graceful shutdown); SIGKILL (9) can't be caught and skips every clean-up; try SIGTERM, wait, then SIGKILL.
>
> **Picture:** announcing closing time versus calling security.

Example ([Day 1](../day-01-linux-essentials.md), section 4): with a 30 s grace period four of five in-flight requests finish; with `kill -9` straight away all five are cut off.

## 3. ⚠️ Outer stop timeout vs inner shutdown timeout
> **In one line:** the service manager's stop timeout (systemd `TimeoutStopSec=`, Kubernetes grace period) must be longer than the app's own shutdown phase, or SIGKILL cuts the graceful shutdown short.
>
> **Picture:** the landlord locks the door before the café's last orders are served.

Example ([Day 1 practice](../day-01-practice-problems.md), P04): grace 30 s with a 20 s stop timeout ends in SIGKILL at 20 s and cuts a 25 s request.

## 4. ⚠️ uniq needs sorted input
> **In one line:** `uniq -c` counts only runs of equal neighbouring lines, so always `sort` first; and `sort -n` compares numbers while plain `sort` compares text.
>
> **Picture:** counting matching socks only when they're already next to each other in the drawer.

Example ([Day 1](../day-01-linux-essentials.md), section 7): `awk '{print $1}' | sort | uniq -c` gives 4, 2, 2 for the three clients; without `sort` the same address would be counted several times.

## 5. ⚠️ The start limit is a sliding window
> **In one line:** systemd refuses a start when `StartLimitBurst=` starts already happened within the last `StartLimitIntervalSec=`; slow crash loops can restart forever without ever hitting it.
>
> **Picture:** a bouncer counting how many times you came in during the last ten minutes, not today.

Example ([Day 1](../day-01-linux-essentials.md), section 8): crashing 1 s after start with `RestartSec=100ms` fails at start 6 (5,500 ms); crashing 2 s after start never fails.

---

## 6. ⚠️ Blob size is bytes, not characters
> **In one line:** the `blob <size>` header counts UTF-8 bytes, so `café` is 5 bytes and 4 characters; using the character count gives a different id from Git.
>
> **Picture:** weighing a parcel, not counting the items inside.

Example ([Day 2 practice](../day-02-practice-problems.md), P01): `café\n` has size 6 in the header.

## 7. ⚠️ Merge vs rebase
> **In one line:** merge keeps history and ids and adds a two-parent commit; rebase rewrites your commits with new ids for a straight line; rebase only what nobody else has.
>
> **Picture:** stapling your chapter in with a note versus retyping it after the latest chapter.

Example ([Day 2](../day-02-git-deep-dive.md), section 6): after the rebase the two feature commits changed from `042f4e1 fe99f42` to `97ccb2a 66d53bf`.

## 8. ⚠️ Up to date vs fast-forward
> **In one line:** if the other branch has nothing you lack, a merge is "up to date" even if you're ahead; only if you have nothing it lacks is it a fast-forward.
>
> **Picture:** if your friend is behind you on the trail there's nothing to catch up; if you're behind, you just walk forward.

Example ([Day 2 practice](../day-02-practice-problems.md), P04): merging C into F (C already merged) is "up to date" with ahead 3, behind 0.

## 9. ⚠️ reset vs revert
> **In one line:** `reset` moves your branch back and rewrites history (only for unpushed work); `revert` adds a new commit that undoes an old one (safe on shared branches).
>
> **Picture:** tearing out a page versus printing a correction notice.

Example ([Day 2](../day-02-git-deep-dive.md), section 8): `git revert HEAD` added `Revert "v2"` and kept v1 and v2 in the log.

---

## 10. ⚠️ Connection refused vs timed out
> **In one line:** refused is a fast "nobody listens on that port" from a live host; timed out is silence, usually a firewall or security group dropping packets.
>
> **Picture:** a shop with the lights on but the door locked versus a shop behind a wall you can't even reach.

Example ([Day 3](../day-03-networking-for-developers.md), section 10): the debugging ladder sends refused to "is the app running and bound right?" and timeout to "security groups, ACLs and routes".

## 11. ⚠️ A cached answer at the exact expiry time
> **In one line:** a cached DNS answer is valid while now < cached time + TTL; at exactly the expiry second the resolver asks upstream again.
>
> **Picture:** milk that's good "until" the date, not on the date.

Example ([Day 3](../day-03-networking-for-developers.md), section 4): with TTL 300, the lookup at t=299 is cached and the one at t=300 gets the new address.

## 12. ⚠️ Usable addresses in a subnet
> **In one line:** a /n block has 2^(32 − n) addresses; classic networks lose 2 (network and broadcast), AWS subnets lose 5.
>
> **Picture:** a street of 16 plots where the council keeps a few for the post box and the bus stop.

Example ([Day 3 practice](../day-03-practice-problems.md), A2): a /20 has 4,096 addresses, 4,091 usable on AWS.

## 13. ⚠️ Outer timeouts must be longer than inner ones
> **In one line:** order timeouts so the innermost layer gives up first; an outer layer that gives up first returns 504 while the inner work continues for nobody.
>
> **Picture:** nested egg timers: the smallest should ring first.

Example ([Day 3 practice](../day-03-practice-problems.md), P04): `browser:30000,lb:60000` is misordered: the browser gives up while the load balancer still waits.

---

## 14. ⚠️ Deleting a file in a later Dockerfile step
> **In one line:** a later `RUN rm` only adds a whiteout marker; the file's bytes stay in the earlier layer, so the image is just as big and a deleted secret is still readable.
>
> **Picture:** painting over a sheet on a projector stack: the sheet underneath still has the drawing.

Example ([Day 4](../day-04-docker-fundamentals.md), section 3): a 200 MB download removed in the next step leaves a 203 MB image.

## 15. ⚠️ Shell-form ENTRYPOINT and signals
> **In one line:** `ENTRYPOINT java -jar app.jar` makes `/bin/sh -c` process 1, which doesn't pass SIGTERM on, so Java never shuts down gracefully and every stop ends in SIGKILL (exit 137).
>
> **Picture:** a receptionist who never passes on the "we're closing" message.

Example ([Day 4](../day-04-docker-fundamentals.md), section 8): shell form always takes the full 10 s and cuts 2 requests; exec form with a 30 s grace period cuts none.

## 16. ⚠️ MaxRAMPercentage too low or too high
> **In one line:** the default 25% wastes most of the container's memory; a percentage that leaves no room for non-heap memory gets the container OOMKilled.
>
> **Picture:** a suitcase limit that counts the shoes and the case, not just the clothes.

Example ([Day 4](../day-04-docker-fundamentals.md), section 9): with a 1,024 MB limit and 250 MB non-heap, 25% leaves 518 MB unused and 80% goes 45 MB over.

## 17. ⚠️ Exactly at the deadline
> **In one line:** a request that finishes exactly when the grace period ends counts as done; one that would finish a moment later is cut by SIGKILL.
>
> **Picture:** a train door closing: you're in if you're through the door when it shuts.

Example ([Day 4 practice](../day-04-practice-problems.md), P03): grace 10,000 ms and a request ending at 10,000 ms is done.

---

## 18. ⚠️ localhost inside a container
> **In one line:** inside a container `localhost` is that container; other services are reached by their service name on the shared network.
>
> **Picture:** ringing your own desk phone and wondering why the database doesn't answer.

Example ([Day 5](../day-05-docker-compose-and-security.md), section 4): `jdbc:postgresql://localhost:5432/shop` from the app gives "connection refused"; `db:5432` works.

## 19. ⚠️ Started is not ready
> **In one line:** short-form `depends_on` only waits for the dependency's container to start; `condition: service_healthy` waits for its health check, and the app should still retry.
>
> **Picture:** the next relay runner leaving when the previous one leaves the blocks, not when the baton arrives.

Example ([Day 5 practice](../day-05-practice-problems.md), P01): `app:20:db=s;db:15:-` starts both at 0, so the app may hit a database that isn't ready.

## 20. ⚠️ Empty versus unset in ${VAR-default}
> **In one line:** the colon forms (`:-`, `:+`, `:?`) treat an empty value like a missing one; the plain forms only react to a missing one.
>
> **Picture:** a form field left blank versus a form field that doesn't exist.

Example ([Day 5 practice](../day-05-practice-problems.md), P03): with `TAG=`, `${TAG:-dev}` gives `dev` but `${TAG-dev}` gives an empty tag.

## 21. ⚠️ down -v and anonymous volumes
> **In one line:** `down` keeps named volumes, `down -v` deletes them, and anonymous volumes aren't reattached by the next `up`, so the data looks gone.
>
> **Picture:** a left-luggage locker with your name on it versus one with a random number you never wrote down.

Example ([Day 5](../day-05-docker-compose-and-security.md), section 5): after `down + up` only the named volume still has data.

---

## 22. ⚠️ Missing labels in != and notin
> **In one line:** `k!=v` and `k notin (...)` are true when the label is missing; `k in (...)` is false when it's missing.
>
> **Picture:** "not wearing a red badge" is true for someone with no badge at all.

Example ([Day 6](../day-06-kubernetes-core.md), section 4): `env in (prod,staging),!track` selects pods without a track label; `track notin (canary)` also selects them.

## 23. ⚠️ maxSurge rounds up, maxUnavailable rounds down
> **In one line:** percentages become pod counts with surge rounded up and unavailable rounded down, so small Deployments never lose a pod with the 25% defaults.
>
> **Picture:** the shop may call in a whole extra person for a quarter of a shift, but never sends home a fraction of one.

Example ([Day 6](../day-06-kubernetes-core.md), section 5): 3 replicas → at most 4 pods, at least 3 available; 10 replicas → 13 and 8.

## 24. ⚠️ Ingress Prefix is element-wise
> **In one line:** `Prefix: /orders` matches `/orders` and `/orders/42` but not `/ordersx` or `/orders-v2`.
>
> **Picture:** a street name must match whole words: "Market Street" isn't "Marketplace".

Example ([Day 6 practice](../day-06-practice-problems.md), P04): `/ordersx` falls through to the `/` rule.

## 25. ⚠️ Deleting an owned pod
> **In one line:** a ReplicaSet replaces any pod you delete; deleting is a restart, scaling the Deployment is a removal.
>
> **Picture:** a thermostat turns the heating back on however many times you switch it off by hand.

Example ([Day 6](../day-06-kubernetes-core.md), section 2): `kubectl delete pod orders-1` → `orders-5` appears in the next pass.

---

## 26. ⚠️ Liveness probes on slow starters
> **In one line:** without a startup probe, liveness counts misses from the start, so an app that needs longer than period × threshold to start is restarted forever.
>
> **Picture:** a doctor declaring a patient dead while they're still being wheeled in.

Example ([Day 7](../day-07-kubernetes-in-production.md), section 2): a 45 s start with liveness every 10 s × 3 is restarted at 30 s; with a startup probe it's up at 50 s.

## 27. ⚠️ HPA tolerance and the scale-down window
> **In one line:** a ratio within 0.1 of 1 changes nothing, and scale-down takes the highest recommendation of the last 5 minutes, so pods stay after short dips.
>
> **Picture:** a manager who ignores tiny queues and waits after a rush before sending staff home.

Example ([Day 7 practice](../day-07-practice-problems.md), P02): ratios 1.1 and 0.9 leave 4 pods untouched.

## 28. ⚠️ Endpoint removal races SIGTERM
> **In one line:** traffic keeps arriving for a few seconds after a pod starts terminating, so stopping at once refuses requests; a preStop sleep covers the gap.
>
> **Picture:** locking the shop door while customers are still walking over from the car park.

Example ([Day 7](../day-07-kubernetes-in-production.md), section 7): no preStop refuses 6 requests; preStop 5 s refuses none.

## 29. ⚠️ Ready exactly at the delay
> **In one line:** a new pod created at c with readiness delay d counts as ready at t when t − c ≥ d, so it's ready in the tick exactly d later.
>
> **Picture:** bread that's baked after 30 minutes is ready at minute 30, not 31.

Example ([Day 7 practice](../day-07-practice-problems.md), P03): `4#1#0#30#10` completes at 120 s.

---

## 30. ⚠️ Speeding up jobs off the critical path
> **In one line:** a parallel pipeline is as long as its longest chain of dependent jobs; making any other job faster changes nothing.
>
> **Picture:** chopping the salad faster while the roast still needs an hour.

Example ([Day 8 practice](../day-08-practice-problems.md), A1): 20 serial minutes become 12 in parallel; the path is build > unit > image > scan > deploy, so faster integration tests gain nothing.

## 31. ⚠️ Cache restore order beats age
> **In one line:** after the exact key, prefixes are tried in order (the key itself, then each restore key) and the newest match is taken only within the first prefix that matches.
>
> **Picture:** a librarian who checks the right shelf first, even if a newer book sits on the next one.

Example ([Day 8](../day-08-ci-cd.md), section 4): a changed pom restores `Linux-maven-bbb222` via `Linux-maven-`, then saves `Linux-maven-ddd444`.

## 32. ⚠️ Rebuilding per environment
> **In one line:** an image rebuilt for production is not the one that was tested; build once per commit and promote the same digest.
>
> **Picture:** shipping a fresh, uninspected box instead of the sealed one that passed inspection.

Example ([Day 8](../day-08-ci-cd.md), section 14): production broke after staging passed because the production build pulled a new base image.

## 33. ⚠️ Canary thresholds at the boundary
> **In one line:** a canary aborts only when its error rate is strictly above max(ratio × baseline, floor); with a zero baseline the floor decides.
>
> **Picture:** a taster who stops the banquet only when a dish is clearly worse than yesterday's.

Example ([Day 8 practice](../day-08-practice-problems.md), P03): baseline 0.20%, ratio 2, floor 0.50%: 0.50% continues, 1.40% aborts at step 2.

---

## 34. ⚠️ Bucket ARN vs object ARN
> **In one line:** `s3:ListBucket` acts on the bucket (`arn:aws:s3:::name`) while object actions act on `arn:aws:s3:::name/*`; a policy with only one of them leaves the other implicitly denied.
>
> **Picture:** a key to the filing cabinet that doesn't open the drawers, or the other way round.

Example ([Day 9](../day-09-aws-cloud-fundamentals.md), section 3): `ListBucket` on `orders-reports/*` is denied implicitly; on `orders-reports` it's allowed.

## 35. ⚠️ An explicit Deny beats every Allow
> **In one line:** IAM looks at all applicable statements; one explicit Deny overrides any number of Allows, whatever the order.
>
> **Picture:** a "closed for repair" sign that no badge can override.

Example ([Day 9 practice](../day-09-practice-problems.md), P01): reading `orders-reports/secret/keys.txt` is `DENY explicit (statement 3)` even though statement 2 allows `orders-reports/*`.

## 36. ⚠️ Network ACLs are stateless
> **In one line:** the reply leaves on the client's ephemeral port (1024 to 65535) and needs its own outbound rule; rules run by number, lowest first.
>
> **Picture:** a checkpoint that inspects the receipt as strictly as the parcel.

Example ([Day 9](../day-09-aws-cloud-fundamentals.md), section 4): outbound allowing only 443 drops the reply to port 50123, so the client times out.

## 37. ⚠️ Five addresses lost per subnet
> **In one line:** every subnet loses its network address, router, DNS, one reserved and broadcast address, so a /24 has 251 usable and a /28 only 11.
>
> **Picture:** a car park where the first four spaces and the last are always coned off.

Example ([Day 9 practice](../day-09-practice-problems.md), A1): /22 gives 1,019 usable, too few for 1,500 pods; /21 gives 2,043.

## 38. ⚠️ Capacity after losing an AZ
> **In one line:** to survive one AZ failure the remaining AZs must carry the peak, so each needs ceil(need ÷ (n - 1)), and an uneven spread is only as good as its worst loss.
>
> **Picture:** any two of three kitchens must cook the whole evening's orders.

Example ([Day 9 practice](../day-09-practice-problems.md), P04): 6, 6, 4 for a peak of 12 is short by 2 if AZ a or b fails.

---

## 39. ⚠️ Visibility timeout shorter than processing
> **In one line:** a message that isn't deleted before its visibility timeout reappears and another consumer processes it too, so the timeout must exceed the worst processing time and handlers must be idempotent.
>
> **Picture:** a ticket that goes back on the rail while the first cook is still plating the dish.

Example ([Day 10](../day-10-serverless-and-managed-services.md), section 4): C takes 40 s with a 30 s timeout and is processed twice.

## 40. ⚠️ Bursts mean cold starts
> **In one line:** each Lambda environment handles one request at a time, so simultaneous requests each open an environment and each pays the cold start.
>
> **Picture:** ten customers arriving at once and ten food stalls being set up.

Example ([Day 10](../day-10-serverless-and-managed-services.md), section 2): five overlapping requests cause five 900 ms cold starts.

## 41. ⚠️ Slower requests raise concurrency
> **In one line:** concurrency is rate × duration, so a slower database raises Lambda concurrency as much as extra traffic and can hit the Region limit.
>
> **Picture:** cars staying longer in the car wash fill the bays as surely as more cars arriving.

Example ([Day 10 practice](../day-10-practice-problems.md), A1): 4,000 rps at 400 ms needs 1,600 concurrent executions, 600 over the default 1,000.

## 42. ⚠️ Idempotency TTL edges
> **In one line:** a stored idempotency key protects only within its time-to-live; a duplicate arriving after it is charged again, and a reused key with a different body should be refused.
>
> **Picture:** a cloakroom that throws away tickets after a day.

Example ([Day 10 practice](../day-10-practice-problems.md), P04): with a 24-hour TTL, a repeat at hour 24 is charged again.

---

## 43. ⚠️ count shifts addresses
> **In one line:** with `count`, removing an item from the middle of a list changes the name at every later index, so Terraform replaces those instances; use `for_each` for anything with an identity.
>
> **Picture:** numbered seats: when guest two leaves, everyone after moves up a seat.

Example ([Day 11](../day-11-infrastructure-as-code.md), section 8): removing "reports" replaces two buckets with `count` but destroys only one with `for_each`.

## 44. ⚠️ Replacements hide in plans
> **In one line:** `-/+` means destroy and create, counted as both an add and a destroy, and on a database or bucket it means data loss; read every plan for it.
>
> **Picture:** a quote that says "repaint" for one wall and "rebuild" for another in the same font.

Example ([Day 11](../day-11-infrastructure-as-code.md), section 5): a new AMI replaces `aws_instance.api`, and the summary reads 2 to add, 2 to change, 2 to destroy.

## 45. ⚠️ No lock, lost update
> **In one line:** two applies without a lock both read the old state, and the last one to write erases the other's records, leaving untracked resources.
>
> **Picture:** two clerks updating copies of the same ledger page and filing whichever finishes last.

Example ([Day 11](../day-11-infrastructure-as-code.md), section 10): the queue exists in the cloud but not in state.

## 46. ⚠️ Same-wave dependencies
> **In one line:** a resource can join a wave only if all its dependencies were placed in earlier waves; marking resources placed during the scan wrongly lets a user start with its dependency.
>
> **Picture:** laying the roof the same morning the walls go up.

Example ([Day 11 practice](../day-11-practice-problems.md), P02): `lt` must come a wave before `asg`, even though `lt` is listed after it.

---

## 47. ⚠️ Counter resets
> **In one line:** a counter drops to 0 when the process restarts, so the increase after a drop is the new value, not a negative number; always `rate()` before summing.
>
> **Picture:** an odometer reset at the garage: add the distance before and after.

Example ([Day 12](../day-12-observability.md), section 3): last minus first gives 0.80 per second; the reset-aware rate is 3.73.

## 48. ⚠️ Percentiles are bucket estimates
> **In one line:** `histogram_quantile` interpolates linearly inside the bucket containing the rank, and anything in the `+Inf` bucket can only be reported as "at least the last bound".
>
> **Picture:** guessing a finishing time from the hour band a runner finished in.

Example ([Day 12 practice](../day-12-practice-problems.md), P02): p99 is 750.0 ms, halfway through the 500 to 1,000 ms bucket; p99.9 is "at least 1000 ms".

## 49. ⚠️ Unbounded labels
> **In one line:** every label combination is a separate series, so one ID-valued label multiplies series by the number of IDs.
>
> **Picture:** a filing cabinet that needs a new drawer for every customer.

Example ([Day 12 practice](../day-12-practice-problems.md), A1): 336,000 series become 16.8 billion with `customer_id`.

## 50. ⚠️ Burn-rate alerts need both windows
> **In one line:** the long window proves the budget is really burning; the short window shows it still is, so the alert stops soon after a fix.
>
> **Picture:** checking both the month's and the morning's spending before calling about the allowance.

Example ([Day 12](../day-12-observability.md), section 9): 16.0 over an hour but 0.5 over 5 minutes stays quiet.

---

## 51. ⚠️ Commitments are paid every hour
> **In one line:** a Savings Plan or reservation costs the same whether used or not, so commit only to the level used in more of the hours than the discounted price ratio.
>
> **Picture:** a yearly gym pass is wasted on the months you don't go.

Example ([Day 13](../day-13-cost-security-reliability.md), section 3): committing to 4 units costs 139.20 a day; committing to the daytime 10 costs 168.00, the same as no commitment.

## 52. ⚠️ Retries multiply
> **In one line:** retrying at every layer multiplies the load on a struggling dependency; retry at one layer, with backoff, jitter and a budget.
>
> **Picture:** every house switching its appliances back on the second the power returns.

Example ([Day 13 practice](../day-13-practice-problems.md), A3): 2,000 requests per second become 54,000 database calls with retries at three layers, 6,000 at one.

## 53. ⚠️ The breaker's failure count resets on success
> **In one line:** a circuit breaker counts consecutive failures while closed; any success resets the count, and a failure in half-open trips again at once.
>
> **Picture:** a fuse that only trips on repeated faults in a row, and trips straight away on a bad test current.

Example ([Day 13 practice](../day-13-practice-problems.md), P03): `XOXOX` with threshold 2 never trips until two failures come together.

## 54. ⚠️ A target equal to the measured figure is met
> **In one line:** a DR strategy meets a workload when its tested RTO and RPO are less than or equal to the targets, and the cheapest qualifying strategy wins even if it isn't listed first.
>
> **Picture:** a train arriving exactly at your deadline still gets you there on time.

Example ([Day 13 practice](../day-13-practice-problems.md), P04): orders with RTO 60 and RPO 15 gets pilot light (60, 15) at 400 instead of warm standby at 1,500.

---

## 55. ⚠️ Environment variables beat profile files
> **In one line:** Spring Boot's later property sources override earlier ones, and OS environment variables come after config files, so a forgotten env var silently overrides `application-prod.yml`.
>
> **Picture:** a sticky note on the fridge overriding the printed house rules.

Example ([Day 14](../day-14-spring-boot-end-to-end.md), section 2): the prod profile sets WARN but `LOGGING_LEVEL_ROOT=INFO` in the Deployment wins.

## 56. ⚠️ Environment names drop dashes
> **In one line:** to bind an env var to a property, replace dots with underscores, remove dashes and upper-case; `APP_MAX_ITEMS` does not bind to `app.max-items`, `APP_MAXITEMS` does.
>
> **Picture:** a postcode written without spaces: the sorting machine reads only the official form.

Example ([Day 14 practice](../day-14-practice-problems.md), P01): `APP_MAX_ITEMS=50` is ignored and the value stays 10.

## 57. ⚠️ Count the rollout surge in the connection budget
> **In one line:** at maximum scale a rollout adds surge pods (rounded up) that open their pools before old pods close, so the budget is (max + surge) × pool.
>
> **Picture:** the next shift arriving before the last one leaves: the car park must hold both.

Example ([Day 14 practice](../day-14-practice-problems.md), A1): 30 pods plus 8 surge at pool 12 need 456 connections, more than the 400 available.

## 58. ⚠️ Old pods break during a schema change
> **In one line:** during a rolling deploy and after a rollback, old and new versions share the database, so check every running version against each phase, not just the newest.
>
> **Picture:** taking out the old kitchen while some of the family still cooks there.

Example ([Day 14 practice](../day-14-practice-problems.md), P03): renaming in one release breaks v1 in phase 1; dropping the column breaks a rollback to v2.
