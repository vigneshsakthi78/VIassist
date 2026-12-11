# Cloud and DevOps Flashcards (cumulative)

**How to use:** read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow (spaced repetition: you remember best what you almost forgot).

Answers are hidden inside ▶ **Answer** arrows (GitHub, VS Code preview and Obsidian fold them; a plain editor shows them directly below the question).

_Built from the interview sections, quick revisions and practice sets of every cloud and DevOps day note. Extended as new notes are added._

**Total cards: 210**

## Cloud and DevOps Day 1: Linux essentials
> **In one line:** files and folders, permissions, processes and signals, ports, logs and text pipelines, systemd, exit codes, disk and memory.
>
> **Picture:** the labels on the switches in a new car.

_Source: `day-01-linux-essentials.md` and `day-01-practice-problems.md`_

**1. Which folders hold configuration, logs and installed apps on a typical Linux server?**
<details><summary>Answer</summary>

`/etc` for configuration, `/var/log` for logs, `/opt` or `/srv` for apps (plus `/tmp` for scratch and `/home` for users).

</details>

**2. What do the three octal digits in `chmod 640` mean?**
<details><summary>Answer</summary>

Owner rw (4+2), group r (4), others nothing; r = 4, w = 2, x = 1.

</details>

**3. Why can you list a folder but not open the files in it?**
<details><summary>Answer</summary>

You have `r` on the folder (list names) but not `x` (enter and reach the files).

</details>

**4. What modes does umask 022 give new files and folders?**
<details><summary>Answer</summary>

644 for files (666 minus 022) and 755 for folders (777 minus 022).

</details>

**5. SIGTERM vs SIGKILL?**
<details><summary>Answer</summary>

SIGTERM (15) is a polite request the app can catch and clean up after; SIGKILL (9) can't be caught and ends the process at once.

</details>

**6. What does Spring Boot do on SIGTERM?**
<details><summary>Answer</summary>

Graceful shutdown: stop accepting new requests, let running ones finish within `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default), then close resources.

</details>

**7. Why must the service manager's stop timeout be longer than Spring's shutdown phase?**
<details><summary>Answer</summary>

Otherwise the manager sends SIGKILL in the middle of the graceful shutdown and cuts requests the app would have finished.

</details>

**8. What do exit codes 143 and 137 mean?**
<details><summary>Answer</summary>

128 + signal: 143 = SIGTERM (15), 137 = SIGKILL (9), often the out-of-memory killer.

</details>

**9. What does "Address already in use" mean and how do you investigate?**
<details><summary>Answer</summary>

Another process listens on that address and port; `ss -ltnp 'sport = :8080'` shows its PID, then stop exactly that PID (SIGTERM first) or change the port.

</details>

**10. What's the difference between binding 127.0.0.1 and 0.0.0.0?**
<details><summary>Answer</summary>

127.0.0.1 accepts connections only from the same machine; 0.0.0.0 accepts them on every IPv4 address of the machine.

</details>

**11. How do you count and rank values in a log column?**
<details><summary>Answer</summary>

`awk '{print $1}' log | sort | uniq -c | sort -rn`; `uniq` only merges neighbours, so sort first.

</details>

**12. What are systemd's default `Restart=`, `RestartSec=` and start limit?**
<details><summary>Answer</summary>

`Restart=no`, `RestartSec=100ms`, and at most 5 starts in 10 s before the unit is marked failed.

</details>

**13. Why add `SuccessExitStatus=143` to a Spring Boot unit?**
<details><summary>Answer</summary>

A JVM stopped by SIGTERM exits with 143; this makes systemd treat a normal stop as clean.

</details>

**14. What does `set -euo pipefail` do in a script?**
<details><summary>Answer</summary>

Stops on any failing command (-e), on unset variables (-u), and on a failure anywhere in a pipeline (pipefail).

</details>

**15. The disk is "full" after you deleted a big log. Why?**
<details><summary>Answer</summary>

A process still has the deleted file open, so the space isn't freed until it closes it; truncate logs instead of deleting them.

</details>

## Cloud and DevOps Day 2: Git deep dive
> **In one line:** blobs, trees and commits, refs and HEAD, merge and merge bases, rebase, conflicts, undoing, workflows, stash, cherry-pick and bisect.
>
> **Picture:** a photo album where every photo is glued in forever and labelled by its fingerprint.

_Source: `day-02-git-deep-dive.md` and `day-02-practice-problems.md`_

**16. What is a blob's id made from?**
<details><summary>Answer</summary>

The SHA-1 of `blob <size in bytes>`, a zero byte, and the file's bytes; the file name isn't part of it.

</details>

**17. What's inside a tree object?**
<details><summary>Answer</summary>

One entry per item in a folder: mode, name and the id of a blob or sub-tree, sorted by name.

</details>

**18. What does a commit object contain?**
<details><summary>Answer</summary>

The root tree id, parent commit ids, author and committer with timestamps, and the message.

</details>

**19. Why can't history be changed quietly in Git?**
<details><summary>Answer</summary>

Changing one byte changes the blob id, which changes every tree above it, the commit id, and every later commit.

</details>

**20. What is a branch on disk?**
<details><summary>Answer</summary>

A small file under `.git/refs/heads` holding one commit id.

</details>

**21. What is a detached HEAD?**
<details><summary>Answer</summary>

HEAD holding a commit id directly instead of naming a branch; new commits there belong to no branch.

</details>

**22. When is a merge a fast-forward?**
<details><summary>Answer</summary>

When your branch is an ancestor of the one you merge: Git just moves the pointer, no merge commit.

</details>

**23. What is the merge base?**
<details><summary>Answer</summary>

The best common ancestor of the two branch tips; a three-way merge compares both sides against it.

</details>

**24. What does rebase do to commit ids?**
<details><summary>Answer</summary>

It replays your commits on a new base, creating new commits with new ids.

</details>

**25. What is the golden rule of rebasing?**
<details><summary>Answer</summary>

Never rebase commits that others already have; on shared branches merge or revert instead.

</details>

**26. Why use `--force-with-lease` instead of `--force`?**
<details><summary>Answer</summary>

It refuses to overwrite the remote branch if someone else pushed since your last fetch.

</details>

**27. When does a merge conflict happen?**
<details><summary>Answer</summary>

When both sides changed the same lines differently compared with the merge base.

</details>

**28. reset --soft, --mixed, --hard?**
<details><summary>Answer</summary>

All move the branch back; soft keeps changes staged, mixed keeps them as edits, hard throws them away.

</details>

**29. How do you undo a commit that's already pushed?**
<details><summary>Answer</summary>

`git revert <id>`: a new commit that undoes it, without rewriting history.

</details>

**30. How many tests does `git bisect` need for 1,000 commits?**
<details><summary>Answer</summary>

About log₂(1,000) ≈ 10.

</details>

## Cloud and DevOps Day 3: Networking for developers
> **In one line:** round trips, CIDR and private ranges, DNS and TTLs, TCP and UDP, TLS chains, pools and timeouts, proxies, load balancers, the debugging ladder.
>
> **Picture:** posting a letter: address, flat number, phone book, registered mail and a sealed envelope.

_Source: `day-03-networking-for-developers.md` and `day-03-practice-problems.md`_

**31. What does a cold HTTPS request pay for that a warm one doesn't?**
<details><summary>Answer</summary>

DNS (if not cached), the TCP handshake (1 RTT) and the TLS handshake (1 RTT for TLS 1.3, 2 for TLS 1.2); a reused connection pays only the request round trip.

</details>

**32. How many addresses does a /24 have, and a /16?**
<details><summary>Answer</summary>

2^8 = 256 and 2^16 = 65,536.

</details>

**33. Which IPv4 ranges are private (RFC 1918)?**
<details><summary>Answer</summary>

10.0.0.0/8, 172.16.0.0/12 (to 172.31.255.255) and 192.168.0.0/16.

</details>

**34. What does a DNS TTL control?**
<details><summary>Answer</summary>

How many seconds resolvers may cache the answer; a change is seen everywhere only after the old TTL expires.

</details>

**35. What should you do with DNS TTLs before a migration?**
<details><summary>Answer</summary>

Lower them (e.g. to 60 s) a day before, switch, then raise them again.

</details>

**36. How long does the JVM cache DNS answers by default?**
<details><summary>Answer</summary>

30 s for successful lookups (no security manager) and 10 s for failed ones.

</details>

**37. TCP vs UDP in one line each?**
<details><summary>Answer</summary>

TCP: connection, reliable ordered byte stream; UDP: independent datagrams, no connection, no delivery guarantee.

</details>

**38. What is an ephemeral port?**
<details><summary>Answer</summary>

The temporary local port the OS picks for an outgoing connection; Linux uses 32768–60999 by default.

</details>

**39. Connection refused vs connect timed out?**
<details><summary>Answer</summary>

Refused: the host answered but nothing listens on the port; timed out: no answer, usually a firewall dropping packets or a dead host.

</details>

**40. What does a TLS client check on a certificate?**
<details><summary>Answer</summary>

The hostname is in its names, every certificate in the chain is within its dates, each is signed by the next, and the chain ends at a trusted root.

</details>

**41. Why must every client have connect and read timeouts?**
<details><summary>Answer</summary>

Without them one slow or silent dependency holds threads forever and the whole service stops responding.

</details>

**42. How do you size a connection pool?**
<details><summary>Answer</summary>

Little's law: connections in use = requests per second × time each holds a connection; add headroom and respect the database's limit.

</details>

**43. What do 502, 503 and 504 from a proxy usually mean?**
<details><summary>Answer</summary>

502: the upstream broke the connection or sent garbage; 503: no healthy upstream or load shedding; 504: the upstream was too slow.

</details>

**44. L4 vs L7 load balancer?**
<details><summary>Answer</summary>

L4 balances TCP/UDP connections by address and port; L7 understands HTTP, routes by path, host or header and usually terminates TLS.

</details>

**45. Why prefer least outstanding requests over round robin?**
<details><summary>Answer</summary>

It stops sending requests to a slow server because that server's outstanding count stays high.

</details>

## Cloud and DevOps Day 4: Docker fundamentals
> **In one line:** layers as content-addressed tars, union filesystem and whiteouts, Dockerfile instructions, the build cache, a Spring Boot multi-stage Dockerfile with layered jars, exec vs shell form and docker stop, JVM memory in containers, image hygiene.
>
> **Picture:** a ready-meal factory: recipe card, sealed frozen meal, the meal on your plate, the supermarket freezer.

_Source: `day-04-docker-fundamentals.md` and `day-04-practice-problems.md`_

**46. Image vs container?**
<details><summary>Answer</summary>

An image is a read-only stack of layers plus settings; a container is a process started from an image with its own writable layer on top.

</details>

**47. What is a layer and how is it named?**
<details><summary>Answer</summary>

A tar of the filesystem changes one build step made, named by the SHA-256 of its bytes; identical layers are stored and transferred once.

</details>

**48. Does `RUN rm big.tar` in a later step make the image smaller?**
<details><summary>Answer</summary>

No: it only adds a whiteout; the bytes stay in the earlier layer. Delete in the same RUN or use a multi-stage build.

</details>

**49. When does Docker re-run a build step?**
<details><summary>Answer</summary>

When the step or anything before it changed (for COPY, the copied files' contents); the first changed step and every step after it re-run.

</details>

**50. What order should a Spring Boot Dockerfile copy things in?**
<details><summary>Answer</summary>

pom.xml, then download dependencies, then src, then package, so code changes don't re-download dependencies.

</details>

**51. What are Spring Boot's four default jar layers?**
<details><summary>Answer</summary>

dependencies, spring-boot-loader, snapshot-dependencies and application, copied in that order.

</details>

**52. How do you extract the layers?**
<details><summary>Answer</summary>

`java -Djarmode=tools -jar app.jar extract --layers --destination extracted`.

</details>

**53. Why use a multi-stage build?**
<details><summary>Answer</summary>

Build with Maven and a JDK in one stage and ship only a JRE plus the app in the last: smaller, safer, faster to pull.

</details>

**54. ENTRYPOINT vs CMD?**
<details><summary>Answer</summary>

ENTRYPOINT is the program; CMD gives default arguments that `docker run image args` replace.

</details>

**55. Why use the exec form of ENTRYPOINT?**
<details><summary>Answer</summary>

The shell form runs under /bin/sh -c, which doesn't pass signals, so Java never gets SIGTERM and every stop ends in SIGKILL.

</details>

**56. What does `docker stop` do?**
<details><summary>Answer</summary>

Sends SIGTERM to process 1, then SIGKILL after the grace period (10 s by default for Linux containers; change with --time or --stop-timeout).

</details>

**57. Exit codes 137 and 143?**
<details><summary>Answer</summary>

137 = 128 + 9, killed by SIGKILL (grace period over or OOM killer); 143 = 128 + 15, ended by SIGTERM.

</details>

**58. How big is the JVM's default max heap in a container?**
<details><summary>Answer</summary>

MaxRAMPercentage = 25% of the container's memory limit (UseContainerSupport is on by default).

</details>

**59. Java heap space OutOfMemoryError vs OOMKilled?**
<details><summary>Answer</summary>

The first is the heap full inside a running JVM; OOMKilled means heap plus non-heap passed the container limit and the kernel killed the process with no log.

</details>

**60. Why deploy by version tag or digest, not latest?**
<details><summary>Answer</summary>

Tags like latest move; a version, commit tag or sha256 digest always means the same image, so you know what runs and can roll back.

</details>

## Cloud and DevOps Day 5: Docker Compose, volumes, networking and image security
> **In one line:** a Compose file for Spring Boot, startup order and health checks, Compose networking, volumes vs bind mounts vs tmpfs, interpolation and secrets, container hardening, digests, scanning and gates, local development, debugging.
>
> **Picture:** a stage manager's sheet: who's on stage, which doors connect the rooms, which props survive between shows.

_Source: `day-05-docker-compose-and-security.md` and `day-05-practice-problems.md`_

**61. How do services in a Compose project find each other?**
<details><summary>Answer</summary>

Compose creates <project>_default and every service resolves the others by service name through Docker's internal DNS.

</details>

**62. What does localhost mean inside a container?**
<details><summary>Answer</summary>

That container itself, so `localhost:5432` from the app doesn't reach the db service; use `db:5432`.

</details>

**63. Does a container need `ports:` to be reached by another container?**
<details><summary>Answer</summary>

No: containers on a shared network use the container port directly; `ports:` only opens a host port.

</details>

**64. What are the three depends_on conditions?**
<details><summary>Answer</summary>

service_started (container started), service_healthy (health check passed), service_completed_successfully (exited with 0).

</details>

**65. Docker HEALTHCHECK defaults?**
<details><summary>Answer</summary>

Interval 30 s, timeout 30 s, start period 0 s, start interval 5 s, retries 3; failures in the start period don't count.

</details>

**66. What survives `docker compose down`?**
<details><summary>Answer</summary>

Named volumes and external resources; containers and the default network are removed. `down -v` also deletes named volumes.

</details>

**67. Why do anonymous volumes "lose" data?**
<details><summary>Answer</summary>

They get random names, so the next `up` after `down` creates new ones instead of reattaching the old ones.

</details>

**68. Named volume vs bind mount?**
<details><summary>Answer</summary>

A named volume is Docker-managed and outlives containers; a bind mount maps a host folder and depends on its path and permissions.

</details>

**69. ${VAR:-d} vs ${VAR-d}?**
<details><summary>Answer</summary>

:- uses d if VAR is unset or empty; - uses d only if VAR is unset.

</details>

**70. Which wins: a shell variable or .env?**
<details><summary>Answer</summary>

The shell variable; .env feeds interpolation only and is the fallback.

</details>

**71. Where do Compose secrets appear in the container?**
<details><summary>Answer</summary>

As files at /run/secrets/<name>; Spring can read them with `spring.config.import=optional:configtree:/run/secrets/`.

</details>

**72. Name the main container hardening settings.**
<details><summary>Answer</summary>

Non-root user, read_only with tmpfs, cap_drop ALL, no-new-privileges, memory and pid limits, no privileged mode, no Docker socket.

</details>

**73. Why pin images by digest?**
<details><summary>Answer</summary>

A tag can be moved; a digest is the SHA-256 of the content, so you run exactly the image you tested.

</details>

**74. What should a CI scan gate fail on?**
<details><summary>Answer</summary>

Fixable CRITICAL and HIGH findings; track the rest with owners and review dates.

</details>

**75. Why compare versions numerically?**
<details><summary>Answer</summary>

As strings 2.9.10 looks newer than 2.10.1, which would hide a vulnerable library.

</details>

## Cloud and DevOps Day 6: Kubernetes core
> **In one line:** desired state and control loops, pods, labels and selectors, Deployments and ReplicaSets, Services, Ingress, ConfigMaps and Secrets, namespaces and kubectl, a request end to end.
>
> **Picture:** a restaurant chain: kitchens, cooks at stations, the area manager who keeps shifts staffed, one phone number, a receptionist, a recipe binder and a safe.

_Source: `day-06-kubernetes-core.md` and `day-06-practice-problems.md`_

**76. What does "desired state" mean in Kubernetes?**
<details><summary>Answer</summary>

You store what you want (e.g. 3 replicas) in the API server; controllers keep reconciling the actual state until it matches.

</details>

**77. What happens when you delete a pod owned by a ReplicaSet?**
<details><summary>Answer</summary>

The ReplicaSet creates a replacement; to remove it, change the Deployment's replicas.

</details>

**78. What is a Pod?**
<details><summary>Answer</summary>

One or more containers sharing an IP, ports and volumes, scheduled together; disposable, never created bare in production.

</details>

**79. Name the six label selector forms.**
<details><summary>Answer</summary>

k=v, k!=v (missing counts as different), k in (a,b), k notin (a,b) (missing counts), k (exists), !k (doesn't exist).

</details>

**80. Deployment vs ReplicaSet?**
<details><summary>Answer</summary>

A ReplicaSet keeps N pods of one template; a Deployment creates a ReplicaSet per template version and moves pods between them for rollouts and rollbacks.

</details>

**81. maxSurge and maxUnavailable defaults and rounding?**
<details><summary>Answer</summary>

Both 25%; surge rounds up, unavailable rounds down (so 3 replicas allow 1 extra and 0 unavailable).

</details>

**82. How many old ReplicaSets does a Deployment keep?**
<details><summary>Answer</summary>

revisionHistoryLimit, 10 by default.

</details>

**83. What does a Service do?**
<details><summary>Answer</summary>

Gives a stable virtual IP and DNS name to the ready pods matching its selector and spreads connections across them.

</details>

**84. port vs targetPort?**
<details><summary>Answer</summary>

port is what clients call on the Service; targetPort is the container's port the traffic is sent to.

</details>

**85. Service types?**
<details><summary>Answer</summary>

ClusterIP (inside, default), NodePort (30000–32767 on every node), LoadBalancer (cloud LB), headless (pod IPs), ExternalName (CNAME).

</details>

**86. Full DNS name of a Service?**
<details><summary>Answer</summary>

name.namespace.svc.cluster.local (short name works within the same namespace).

</details>

**87. How does Ingress Prefix matching work?**
<details><summary>Answer</summary>

Element by element on /: /foo/bar matches /foo/bar/baz but not /foo/barbaz; longest match wins, then Exact over Prefix.

</details>

**88. How do pods see ConfigMap changes?**
<details><summary>Answer</summary>

Env vars only after a restart; mounted files eventually; subPath mounts never.

</details>

**89. Are Secrets encrypted?**
<details><summary>Answer</summary>

Not by default: base64 in etcd, unencrypted; use encryption at rest, RBAC and an external secret manager.

</details>

**90. Why prefer `kubectl apply` of files in Git over `kubectl scale` or `set image`?**
<details><summary>Answer</summary>

The next apply of the file silently reverts imperative changes; Git stays the single truth.

</details>

## Cloud and DevOps Day 7: Kubernetes in production
> **In one line:** probes, requests and limits, QoS and eviction, the HPA, rollouts with readiness, graceful termination, CrashLoopBackOff, the debugging toolkit, PDBs and spreading.
>
> **Picture:** a hospital ward: check-ups, a bed and meal plan, extra staff at busy times, handovers one bed at a time, the patient chart.

_Source: `day-07-kubernetes-in-production.md` and `day-07-practice-problems.md`_

**91. Startup vs readiness vs liveness probe?**
<details><summary>Answer</summary>

Startup: finished starting (others wait); readiness: should get traffic (failure removes from endpoints); liveness: stuck (failure restarts).

</details>

**92. Probe defaults?**
<details><summary>Answer</summary>

periodSeconds 10, timeoutSeconds 1, failureThreshold 3, successThreshold 1, initialDelaySeconds 0.

</details>

**93. Why must liveness never check the database?**
<details><summary>Answer</summary>

A database blip would restart every pod at once and turn a small outage into a big one.

</details>

**94. How does a startup probe help a slow starter?**
<details><summary>Answer</summary>

It gives a big budget (period × threshold) only to startup; liveness doesn't count misses until it passes.

</details>

**95. Requests vs limits?**
<details><summary>Answer</summary>

Requests are reserved for scheduling; limits cap usage: CPU is throttled, memory over the limit is OOMKilled (137).

</details>

**96. QoS classes?**
<details><summary>Answer</summary>

Guaranteed (requests = limits everywhere), Burstable (some set), BestEffort (none); BestEffort is evicted first.

</details>

**97. HPA formula?**
<details><summary>Answer</summary>

desired = ceil(current × currentMetric ÷ target), skipped within a 0.1 tolerance, clamped to min/max.

</details>

**98. How does the HPA scale down?**
<details><summary>Answer</summary>

It uses the highest recommendation from the last 300 s (stabilisation window); scale-up has no window.

</details>

**99. CPU utilisation in an HPA is relative to what?**
<details><summary>Answer</summary>

The pods' CPU requests, so requests must be set.

</details>

**100. What happens to a rollout whose new pods never become ready?**
<details><summary>Answer</summary>

It stalls with old pods serving; after progressDeadlineSeconds (600) it's marked failed; roll back.

</details>

**101. Why a preStop sleep?**
<details><summary>Answer</summary>

Endpoint removal and SIGTERM happen at the same time; sleeping 5–10 s lets traffic stop arriving before the app stops accepting.

</details>

**102. Default termination grace period?**
<details><summary>Answer</summary>

30 seconds; it must cover preStop plus the app's shutdown.

</details>

**103. CrashLoopBackOff back-off?**
<details><summary>Answer</summary>

10 s, 20 s, 40 s … capped at 300 s; reset after 10 minutes of running fine.

</details>

**104. First commands for a crash loop?**
<details><summary>Answer</summary>

kubectl logs <pod> --previous and kubectl describe pod (exit code, reason, events).

</details>

**105. What does a PodDisruptionBudget protect against?**
<details><summary>Answer</summary>

Voluntary disruptions (drains, upgrades) taking too many pods at once; not node crashes.

</details>

## Cloud and DevOps Day 8: CI/CD
> **In one line:** CI vs delivery vs deployment, pipeline stages and the critical path, GitHub Actions, caching, testing gates, build once and promote, Jenkins, deployment strategies, pipeline security, DORA metrics.
>
> **Picture:** a factory line: stations in order, inspections that stop the belt, one sealed box shipped everywhere, a dashboard of trips and damages.

_Source: `day-08-ci-cd.md` and `day-08-practice-problems.md`_

**106. CI vs continuous delivery vs continuous deployment?**
<details><summary>Answer</summary>

CI builds and tests every change; delivery keeps every change releasable with a manual go; deployment releases every passing change automatically.

</details>

**107. What sets a parallel pipeline's duration?**
<details><summary>Answer</summary>

The critical path: the longest chain of dependent jobs; speeding up jobs off it gains nothing.

</details>

**108. How does GitHub Actions pick a cache?**
<details><summary>Answer</summary>

Exact key first; otherwise the newest entry matching the key as a prefix, then each restore key in order; a new entry is saved under the exact key after a miss or partial restore.

</details>

**109. What should a Maven cache key contain?**
<details><summary>Answer</summary>

OS, tool and `hashFiles('**/pom.xml')`; cache `~/.m2/repository`, not `target/`.

</details>

**110. When are unused GitHub Actions caches evicted?**
<details><summary>Answer</summary>

After 7 days without access, and when the repository goes over its cache limit (10 GB by default).

</details>

**111. Typical testing gates?**
<details><summary>Answer</summary>

All tests pass, coverage floor and maximum drop, no fixable CRITICAL/HIGH vulnerabilities, static-analysis findings, smoke tests after deploy.

</details>

**112. Why build once and promote?**
<details><summary>Answer</summary>

Production then runs exactly the image that passed every test; rebuilding can change dependencies or base images.

</details>

**113. How should images be tagged for deploys?**
<details><summary>Answer</summary>

By commit SHA (or version), deployed by digest; never `latest`.

</details>

**114. Jenkins `post` conditions?**
<details><summary>Answer</summary>

always, success, failure, unstable, changed, fixed, regression, aborted, cleanup (among others).

</details>

**115. Rolling vs blue-green vs canary?**
<details><summary>Answer</summary>

Rolling replaces pods gradually; blue-green switches all traffic to a fully started copy; canary shifts growing traffic while comparing metrics and rolls back automatically.

</details>

**116. Canary abort rule from the note?**
<details><summary>Answer</summary>

Abort when the canary error rate is above ratio × baseline and above an absolute floor; otherwise continue to the next step.

</details>

**117. How do pipelines get cloud access safely?**
<details><summary>Answer</summary>

OIDC federation to a short-lived, scoped role (`id-token: write`), not stored access keys.

</details>

**118. Three GitHub Actions hardening steps?**
<details><summary>Answer</summary>

Read-only default `permissions`, actions pinned to commit SHAs, no secrets for fork pull requests (beware `pull_request_target`).

</details>

**119. What does a `concurrency` group do?**
<details><summary>Answer</summary>

Only one run per group at a time; others queue, or older ones are cancelled with `cancel-in-progress`.

</details>

**120. The four DORA metrics?**
<details><summary>Answer</summary>

Deployment frequency, lead time for changes, change failure rate, time to restore service.

</details>

## Cloud and DevOps Day 9: Cloud fundamentals with AWS
> **In one line:** Regions and AZs, shared responsibility, IAM evaluation, VPC subnets and routing, security groups vs NACLs, EC2 and pricing, S3, RDS Multi-AZ and replicas, multi-AZ design, credentials for Spring Boot, Well-Architected.
>
> **Picture:** a city with hospitals in several districts, a badge system, a gated estate with guards, and a left-luggage office.

_Source: `day-09-aws-cloud-fundamentals.md` and `day-09-practice-problems.md`_

**121. Region vs Availability Zone?**
<details><summary>Answer</summary>

A Region is a geographic area; AZs are isolated data centres inside it with separate power and networking, joined by fast private links.

</details>

**122. How do parallel copies and series components combine?**
<details><summary>Answer</summary>

Parallel copies multiply unavailability (1 - (1 - a)^n); components in series multiply availability.

</details>

**123. Shared responsibility in one sentence?**
<details><summary>Answer</summary>

AWS secures the cloud (facilities, hardware, hypervisor, managed internals); you secure what's in it (data, IAM, network rules, EC2 OS, configuration).

</details>

**124. IAM evaluation order?**
<details><summary>Answer</summary>

Default deny; an explicit Deny in any applicable policy wins; otherwise an applicable Allow grants access.

</details>

**125. Which ARN does s3:ListBucket need?**
<details><summary>Answer</summary>

The bucket ARN (`arn:aws:s3:::bucket`); object actions such as GetObject use `arn:aws:s3:::bucket/*`.

</details>

**126. User vs role?**
<details><summary>Answer</summary>

A user has long-term credentials; a role is assumed and gives temporary STS credentials; workloads and CI should use roles.

</details>

**127. Subnet size limits and reserved addresses?**
<details><summary>Answer</summary>

/16 to /28; the first four and the last address of each subnet are reserved (5 in total).

</details>

**128. What makes a subnet public?**
<details><summary>Answer</summary>

Its route table sends 0.0.0.0/0 to an internet gateway; private subnets go out through a NAT gateway, if at all.

</details>

**129. Security group vs network ACL?**
<details><summary>Answer</summary>

Security groups are stateful allow-lists on interfaces; NACLs are stateless, numbered allow and deny rules on subnets, lowest number first.

</details>

**130. EC2 purchase options?**
<details><summary>Answer</summary>

On-Demand, Savings Plans or Reserved Instances (1 or 3 year commitment), and Spot (cheap, two-minute interruption notice).

</details>

**131. S3 consistency and upload size?**
<details><summary>Answer</summary>

Strong read-after-write for PUT and DELETE of objects; one PUT up to 5 GB, multipart upload for larger objects.

</details>

**132. RDS Multi-AZ vs read replica?**
<details><summary>Answer</summary>

Multi-AZ: synchronous standby for automatic failover, serves no traffic; read replica: asynchronous copy for reads, can lag.

</details>

**133. Instances per AZ to survive losing one of n AZs?**
<details><summary>Answer</summary>

ceil(need ÷ (n - 1)) per AZ; for 12: 12 each over 2 AZs (24), 6 each over 3 (18).

</details>

**134. How does a Spring Boot app get AWS credentials?**
<details><summary>Answer</summary>

From its compute role (instance profile, task role, Pod Identity or IRSA) through the SDK's default credentials provider chain.

</details>

**135. The six Well-Architected pillars?**
<details><summary>Answer</summary>

Operational excellence, security, reliability, performance efficiency, cost optimization, sustainability.

</details>

## Cloud and DevOps Day 10: Serverless and managed services
> **In one line:** Lambda environments and cold starts, concurrency and limits, cost vs containers, SQS visibility and DLQs, SNS fan-out, API Gateway throttling, idempotency, async patterns, choosing serverless.
>
> **Picture:** a taxi rank and a food court with stalls that open on demand, a ticket rail, a newsroom wire, a cloakroom.

_Source: `day-10-serverless-and-managed-services.md` and `day-10-practice-problems.md`_

**136. What is a Lambda cold start?**
<details><summary>Answer</summary>

Creating a new execution environment: loading code, starting the runtime and running init code before the first request.

</details>

**137. How many requests does one Lambda execution environment handle at once?**
<details><summary>Answer</summary>

One; overlapping requests need separate environments.

</details>

**138. Lambda memory, timeout and payload limits?**
<details><summary>Answer</summary>

128 MB to 10,240 MB; timeout default 3 s, up to 1,800 s; 6 MB each way synchronous, 1 MB asynchronous.

</details>

**139. Lambda concurrency formula and default limit?**
<details><summary>Answer</summary>

Requests per second × duration in seconds; 1,000 per Region by default, shared by all functions.

</details>

**140. How do you cut Java cold starts on Lambda?**
<details><summary>Answer</summary>

SnapStart, init work outside the handler, fewer beans, more memory, provisioned concurrency for hot paths.

</details>

**141. SQS visibility timeout default and maximum?**
<details><summary>Answer</summary>

30 seconds default, up to 12 hours.

</details>

**142. SQS retention and message size?**
<details><summary>Answer</summary>

4 days by default, up to 14 days; messages up to 1 MiB.

</details>

**143. Standard vs FIFO queue?**
<details><summary>Answer</summary>

Standard: at-least-once, best-effort order, huge throughput. FIFO: strict order per group, exactly-once processing, limited throughput.

</details>

**144. When does a message go to the dead-letter queue?**
<details><summary>Answer</summary>

After it has been received maxReceiveCount times without being deleted.

</details>

**145. Why must queue consumers be idempotent?**
<details><summary>Answer</summary>

Delivery is at least once and slow processing past the visibility timeout causes redelivery, so the same message can be handled twice.

</details>

**146. SNS vs SQS?**
<details><summary>Answer</summary>

SNS pushes each message to every subscriber (fan-out, filter policies); SQS holds messages for one consumer to pull and delete.

</details>

**147. API Gateway REST limits to remember?**
<details><summary>Answer</summary>

Integration timeout 29 s by default, 10 MB payload, 10,000 rps default account throttle, token bucket throttling with 429s.

</details>

**148. How should work longer than 29 seconds be exposed?**
<details><summary>Answer</summary>

Asynchronously: return 202 with a job id, queue the work, let the client poll or get a callback.

</details>

**149. How should an SQS visibility timeout relate to a Lambda consumer's timeout?**
<details><summary>Answer</summary>

Well above it (several times), so messages aren't redelivered while a batch is still running.

</details>

**150. When are containers better than Lambda?**
<details><summary>Answer</summary>

Steady high traffic, strict latency without cold starts, work over 30 minutes, heavy pooled database access, existing Spring platforms.

</details>

## Cloud and DevOps Day 11: Infrastructure as code with Terraform
> **In one line:** declarative IaC, providers and resources, the dependency graph, state and locking, plan actions, the workflow, drift, count vs for_each, modules and environments, lifecycle rules, Terraform in CI.
>
> **Picture:** an architect's drawings, a cloakroom ledger, a decorator's quote, numbered seats versus name cards.

_Source: `day-11-infrastructure-as-code.md` and `day-11-practice-problems.md`_

**151. Declarative vs imperative infrastructure?**
<details><summary>Answer</summary>

Declarative describes the end state and the tool computes the steps (idempotent); imperative lists steps that may break when rerun.

</details>

**152. What does Terraform state hold?**
<details><summary>Answer</summary>

Bindings from resource addresses to real object IDs and their last known attributes, plus outputs and dependencies.

</details>

**153. Why is state sensitive?**
<details><summary>Answer</summary>

It stores attribute values, including secrets, in plain text.

</details>

**154. How is state locking enabled on the S3 backend today?**
<details><summary>Answer</summary>

`use_lockfile = true`; DynamoDB-based locking is deprecated.

</details>

**155. What does terraform plan do by default?**
<details><summary>Answer</summary>

Refreshes state from real objects, compares with configuration and lists actions without changing anything.

</details>

**156. Plan symbols?**
<details><summary>Answer</summary>

`+` create, `~` update in place, `-/+` replace (destroy and create), `-` destroy.

</details>

**157. How is a replacement counted in the plan summary?**
<details><summary>Answer</summary>

As one to add and one to destroy.

</details>

**158. What does -detailed-exitcode return?**
<details><summary>Answer</summary>

0 no changes, 1 error, 2 changes present.

</details>

**159. Why save a plan with -out?**
<details><summary>Answer</summary>

So apply performs exactly the reviewed changes.

</details>

**160. count vs for_each?**
<details><summary>Answer</summary>

count addresses by index (removing a middle item shifts later ones); for_each addresses by key (only the removed item changes).

</details>

**161. How do you rename or refactor addresses without recreating resources?**
<details><summary>Answer</summary>

`moved` blocks (or `terraform state mv`).

</details>

**162. How do you bring an existing resource under Terraform?**
<details><summary>Answer</summary>

A matching resource block plus an `import` block with the real ID, then plan until clean.

</details>

**163. What does create_before_destroy do?**
<details><summary>Answer</summary>

Creates the replacement first, then destroys the old object, avoiding downtime (names must be unique).

</details>

**164. Does prevent_destroy protect against deleting the resource block?**
<details><summary>Answer</summary>

No; removing the configuration destroys it anyway, so add cloud-side deletion protection too.

</details>

**165. How should Terraform run in CI?**
<details><summary>Answer</summary>

PR: fmt, validate, scan, plan posted; merge: plan -out, approval, apply the saved plan with an OIDC role; nightly drift plan.

</details>

## Cloud and DevOps Day 12: Observability in the cloud
> **In one line:** metrics, logs and traces, golden signals, structured logs, Prometheus metric types, rate and histogram_quantile, cardinality, distributed tracing, OpenTelemetry and the Collector, sampling, SLOs and burn rates, AWS options.
>
> **Picture:** a car's warning lights, a ship's log, a parcel's tracking history, a monthly allowance.

_Source: `day-12-observability.md` and `day-12-practice-problems.md`_

**166. Metrics vs logs vs traces?**
<details><summary>Answer</summary>

Metrics: cheap numbers over time for alerts and trends; logs: detailed events; traces: one request's path and timing across services.

</details>

**167. The four golden signals?**
<details><summary>Answer</summary>

Latency, traffic, errors, saturation.

</details>

**168. RED and USE?**
<details><summary>Answer</summary>

RED for request services: rate, errors, duration. USE for resources: utilisation, saturation, errors.

</details>

**169. Prometheus metric types?**
<details><summary>Answer</summary>

Counter (only up, resets on restart), gauge (any value), histogram (cumulative buckets plus _sum and _count), summary (client-side quantiles, not aggregatable).

</details>

**170. How does Prometheus collect metrics?**
<details><summary>Answer</summary>

It pulls (scrapes) HTTP endpoints such as /actuator/prometheus; pushing goes through a gateway.

</details>

**171. Why rate() before sum()?**
<details><summary>Answer</summary>

rate() handles counter resets per series; summing raw counters first mixes resets and breaks the result.

</details>

**172. How does histogram_quantile estimate a percentile?**
<details><summary>Answer</summary>

Finds the bucket containing the rank and interpolates linearly inside it; in the +Inf bucket it returns the highest finite bound.

</details>

**173. What is cardinality?**
<details><summary>Answer</summary>

The number of unique label combinations; each is a time series, so unbounded labels like user IDs explode storage and cost.

</details>

**174. What does a W3C traceparent header contain?**
<details><summary>Answer</summary>

Version, a 16-byte trace ID, the 8-byte parent span ID, and flags (sampled).

</details>

**175. What is self time in a trace?**
<details><summary>Answer</summary>

A span's duration minus its children's; where the time is actually spent.

</details>

**176. What does the OpenTelemetry Collector do?**
<details><summary>Answer</summary>

Receives telemetry (OTLP and others), processes it (batching, attributes, scrubbing, sampling) and exports it to backends.

</details>

**177. Head vs tail sampling?**
<details><summary>Answer</summary>

Head decides at the start (cheap, blind to errors); tail decides after the trace ends (keeps errors and slow traces, needs buffering).

</details>

**178. How big is a 99.9% error budget over 30 days?**
<details><summary>Answer</summary>

0.1%, about 43.2 minutes of total outage.

</details>

**179. SRE workbook burn-rate starting points?**
<details><summary>Answer</summary>

Page at 14.4 over 1 h (with a 5 m short window) and 6 over 6 h; ticket at 1 over 3 days.

</details>

**180. How do you enable JSON logs in Spring Boot?**
<details><summary>Answer</summary>

`logging.structured.format.console` set to `ecs`, `gelf` or `logstash`.

</details>

## Cloud and DevOps Day 13: Cloud cost, security and reliability
> **In one line:** cost drivers and quick wins, pricing models, tagging and budgets, least privilege, secrets and envelope encryption, defence in depth, timeouts, retries with jitter, circuit breakers, RTO and RPO, DR strategies, game days.
>
> **Picture:** lights left on in empty rooms, a gym pass, a hotel key card, a safe-deposit box, staggered appliances after a power cut, spare house keys.

_Source: `day-13-cost-security-reliability.md` and `day-13-practice-problems.md`_

**181. Biggest quick wins on a cloud bill?**
<details><summary>Answer</summary>

Turn idle and non-production resources off outside hours, rightsize from metrics, VPC endpoints instead of NAT for AWS traffic, retention on logs and snapshots; commit only after that.

</details>

**182. How much should a Savings Plan cover?**
<details><summary>Answer</summary>

Only the steady baseline: a committed unit pays off only if it is used in more of the hours than the discounted price ratio.

</details>

**183. What notice does a Spot Instance get?**
<details><summary>Answer</summary>

A two-minute interruption notice before it is stopped or terminated.

</details>

**184. What must you do before tags show up in billing?**
<details><summary>Answer</summary>

Activate them as cost allocation tags.

</details>

**185. What can AWS Budgets alert on?**
<details><summary>Answer</summary>

Actual and forecasted spend against a threshold.

</details>

**186. Why use an S3 gateway endpoint?**
<details><summary>Answer</summary>

S3 traffic stays off the NAT gateway, avoiding its per-GB processing charge; gateway endpoints have no additional charge.

</details>

**187. Name the Well-Architected security design principles.**
<details><summary>Answer</summary>

Strong identity foundation, traceability, security at all layers, protect data in transit and at rest, keep people away from data, prepare for security events.

</details>

**188. Why roles instead of access keys?**
<details><summary>Answer</summary>

Roles give short-lived credentials that rotate automatically; keys are long-lived and leak through code, logs and laptops.

</details>

**189. How do you shrink an over-broad role?**
<details><summary>Answer</summary>

Use IAM last-accessed data or Access Analyzer policy generation from CloudTrail activity, remove unused actions (destructive and `iam:` first), and check for rare jobs.

</details>

**190. What is envelope encryption?**
<details><summary>Answer</summary>

A data key encrypts the data; a KMS key encrypts the data key, which is stored beside the data.

</details>

**191. Why add jitter to backoff?**
<details><summary>Answer</summary>

Without it, clients that failed together retry together and overload the recovering service again.

</details>

**192. How do retries multiply across layers?**
<details><summary>Answer</summary>

Each layer multiplies the calls below it: 3 layers with 1 call plus 2 retries each give up to 27 calls per request.

</details>

**193. Circuit breaker states?**
<details><summary>Answer</summary>

Closed (calls pass, failures counted), open (fail fast for a wait time), half-open (a trial call: success closes, failure re-opens).

</details>

**194. RTO vs RPO?**
<details><summary>Answer</summary>

RTO is the maximum acceptable downtime; RPO is the maximum acceptable time since the last recovery point (data loss).

</details>

**195. The four DR strategies?**
<details><summary>Answer</summary>

Backup and restore, pilot light, warm standby, multi-site active/active, from cheapest and slowest to most expensive and fastest.

</details>

## Cloud and DevOps Day 14: Deploying a Spring Boot service end to end
> **In one line:** the commit-to-customer map, configuration precedence, probes and graceful shutdown, the layered image, Terraform for the service, manifests and capacity, CI with OIDC and GitOps, expand-and-contract migrations, observability and cost, the readiness review and day 2.
>
> **Picture:** a parcel's journey, one car model with local plates, a shop closing for the night, a restaurant rota, moving house while living in it, a pre-flight checklist.

_Source: `day-14-spring-boot-end-to-end.md` and `day-14-practice-problems.md`_

**196. Which Spring Boot property source wins?**
<details><summary>Answer</summary>

Later sources override earlier ones: config files (profile over default, outside the jar over inside), then OS environment variables, system properties, SPRING_APPLICATION_JSON, command-line arguments.

</details>

**197. How do you turn a property name into an environment variable?**
<details><summary>Answer</summary>

Replace dots with underscores, remove dashes, upper-case: `spring.main.log-startup-info` becomes `SPRING_MAIN_LOGSTARTUPINFO`.

</details>

**198. Where are Spring Boot's Kubernetes probes?**
<details><summary>Answer</summary>

`/actuator/health/liveness` and `/actuator/health/readiness` (health groups), ideally on a separate management port.

</details>

**199. What goes in liveness, and what doesn't?**
<details><summary>Answer</summary>

Only the app's own health; never external dependencies like the database, or one blip restarts every pod.

</details>

**200. The shutdown budget?**
<details><summary>Answer</summary>

`preStop` sleep + Spring's `timeout-per-shutdown-phase` + JVM exit time must fit in `terminationGracePeriodSeconds` (default 30 s).

</details>

**201. Is graceful shutdown on by default in Spring Boot?**
<details><summary>Answer</summary>

Yes, for Tomcat, Jetty and Reactor Netty; set the timeout with `spring.lifecycle.timeout-per-shutdown-phase`.

</details>

**202. Spring Boot's default jar layers, in order?**
<details><summary>Answer</summary>

dependencies, spring-boot-loader, snapshot-dependencies, application; extract with `java -Djarmode=tools -jar app.jar extract --layers`.

</details>

**203. How do pods get AWS permissions without keys?**
<details><summary>Answer</summary>

EKS Pod Identity (or IRSA): the service account maps to a narrow IAM role with short-lived credentials.

</details>

**204. How do you size replicas?**
<details><summary>Answer</summary>

Load-test one pod at the latency target, plan at about 70%, make it survive losing one AZ, then set HPA min and max.

</details>

**205. What is the connection budget?**
<details><summary>Answer</summary>

(HPA max + rollout surge) × pool size must fit the database's usable connections.

</details>

**206. Why GitOps for deployment?**
<details><summary>Answer</summary>

Every deploy is a reviewed commit, the cluster is reconciled to Git, drift is reverted, rollback is `git revert`.

</details>

**207. What is expand and contract?**
<details><summary>Answer</summary>

Add new schema first, deploy code that works with both, backfill, switch, and drop the old only after the rollback window.

</details>

**208. Why can't you rename a column in one release?**
<details><summary>Answer</summary>

Old pods still running mid-rollout (or after a rollback) need the old column and fail.

</details>

**209. What makes a go-live NO-GO?**
<details><summary>Answer</summary>

Any failed blocking item (SLO alerts, runbooks, load test, rollback, restore, on-call), or too many small gaps by the agreed rule.

</details>

**210. What's the day-2 first move after a bad deploy?**
<details><summary>Answer</summary>

Roll back through Git (revert the tag bump) or the canary abort, then investigate.

</details>
