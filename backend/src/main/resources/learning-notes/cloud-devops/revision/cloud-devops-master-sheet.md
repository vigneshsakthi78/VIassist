# Cloud and DevOps Master Sheet

**Goal:** the whole 14-day track on a few pages: one block per day with its rule of thumb and the ten lines worth remembering, then the numbers, commands and decision guides that interviews and on-call shifts keep asking for. Read it the night before an interview; open the day notes for anything that feels thin.

## 1. Map of the track
> **In one line:** fourteen days in four blocks, each tested by one quiz, then four mocks that mix everything.
>
> **Picture:** a route map with four legs and a final exam at the end.

| Block | Days | Quiz |
|---|---|---|
| Foundations: Linux, Git, networking, Docker | [1](../day-01-linux-essentials.md), [2](../day-02-git-deep-dive.md), [3](../day-03-networking-for-developers.md), [4](../day-04-docker-fundamentals.md) | [Quiz 1](quiz-01.md) |
| Containers to Kubernetes and delivery | [5](../day-05-docker-compose-and-security.md), [6](../day-06-kubernetes-core.md), [7](../day-07-kubernetes-in-production.md), [8](../day-08-ci-cd.md) | [Quiz 2](quiz-02.md) |
| AWS, serverless, infrastructure as code | [9](../day-09-aws-cloud-fundamentals.md), [10](../day-10-serverless-and-managed-services.md), [11](../day-11-infrastructure-as-code.md) | [Quiz 3](quiz-03.md) |
| Running it well and end to end | [12](../day-12-observability.md), [13](../day-13-cost-security-reliability.md), [14](../day-14-spring-boot-end-to-end.md) | [Quiz 4](quiz-04.md) |
| New problems under time pressure | all | [Mock 1](mock-01.md) VMs to Kubernetes, [Mock 2](mock-02.md) slow checkout, [Mock 3](mock-03.md) multi-Region DR, [Mock 4](mock-04.md) serverless pipeline |

Revision tools: the [scenario bank](cloud-devops-scenarios.md), [flashcards](flashcards.md), [weak spots](weak-spots.md) and the [revision plan](revision-plan.md).

## 2. Day 1: Linux Essentials for Developers
> **In one line:** be comfortable on the Linux server your Spring Boot service runs on: move around the file tree, read and fix permissions, understand processes and signals (and why graceful shutdown matters), find who is using a port, read logs with `grep`, `awk`, `sort` and `uniq`, and run your app as a `systemd` service that restarts itself.
>
> **Picture:** the engine room of the ship: everything else runs on it.

- `/etc` config, `/var/log` logs, `/opt` apps, `/tmp` scratch; `.` here, `..` up.
- Permissions: owner, group, others × rwx; r = 4, w = 2, x = 1; folders need `x` to enter; umask 022 gives 644 and 755.
- Never 777 and never root for apps; secrets 600.
- SIGTERM (15) first, then wait, SIGKILL (9) only if needed; exit 143 = SIGTERM, 137 = SIGKILL.
- Spring Boot shuts down gracefully on SIGTERM; the outer stop timeout must exceed the inner one.
- One listener per address and port; `127.0.0.1` is local only; `ss -ltnp` shows who listens.
- Logs: `tail -f`, `journalctl -u unit`, `grep -B/-A`; anchor patterns to the right field.
- `awk '{print $1}' | sort | uniq -c | sort -rn` counts and ranks anything.
- systemd: `Restart=on-failure`, `RestartSec=` (default 100 ms), `TimeoutStopSec=` (default 90 s), start limit 5 in 10 s.
- Scripts: `set -euo pipefail`; check `df -h`, `du -sh`, `free -h` before blaming code.

Full note: [Day 1](../day-01-linux-essentials.md); practice: [Day 1 practice set](../day-01-practice-problems.md).

## 3. Day 2: Git Deep Dive
> **In one line:** understand Git from the inside so nothing it does surprises you: how it stores files (blobs), folders (trees) and snapshots (commits) by the hash of their content, why a branch is just a 41-byte file, what really happens in a fast-forward, a three-way merge and a rebase, how conflicts arise and get resolved, how to undo almost anything, and which team workflow fits which situation.
>
> **Picture:** a time machine for files, with a label on every trip.

- Objects: blob (content), tree (folder), commit (snapshot + parents + author + message); id = SHA-1 of `type size\0content`.
- Same content → same id; one changed byte changes every id above it.
- A branch is a file with a commit id; HEAD names the current branch (or a commit, when detached).
- Fast-forward moves a pointer; a three-way merge uses the merge base and makes a two-parent commit.
- Rebase replays commits with new ids: linear history, but never on shared commits; push with `--force-with-lease`.
- Conflicts = both sides changed the same lines; resolve, `git add`, commit; diff3 shows the base.
- restore (edits), reset soft/mixed/hard (move the branch), revert (new undo commit), reflog (find anything).
- Workflows: trunk-based, GitHub flow, GitFlow; protect main, small PRs, merge often.
- stash shelves, cherry-pick copies one commit, bisect finds a bad commit in about log₂(N) tests.
- Never commit secrets or build output; a leaked secret must be rotated.

Full note: [Day 2](../day-02-git-deep-dive.md); practice: [Day 2 practice set](../day-02-practice-problems.md).

## 4. Day 3: Networking for Developers
> **In one line:** know what happens on the wire between a user's browser and your Spring Boot service, well enough to debug it: IP addresses and CIDR ranges, DNS names and their caching, TCP connections and UDP datagrams, ports, TLS certificates and handshakes, keep-alive and connection pools, proxies, and load balancers with health checks.
>
> **Picture:** the postal system: address, route, door and handshake.

- IP finds the machine, port finds the program; private ranges are 10/8, 172.16/12, 192.168/16.
- `/n` leaves 32 − n host bits: a /24 has 256 addresses.
- DNS: A, AAAA, CNAME, MX, TXT, NS; answers are cached for their TTL; the JVM caches for 30 s by default.
- TCP: handshake, reliable stream; UDP: datagrams, no guarantee; client ports are ephemeral (32768–60999 on Linux).
- A cold HTTPS request costs DNS + TCP (1 RTT) + TLS 1.3 (1 RTT) + request; a warm one costs just the request.
- TLS: certificate names, dates and chain to a trusted root; renew automatically; never disable verification.
- Always set connect and read timeouts; size pools with Little's law.
- Reverse proxies terminate TLS and forward `X-Forwarded-For`/`-Proto`; 502 broken upstream, 503 none healthy, 504 too slow.
- Load balancers: L4 vs L7; least outstanding requests routes around slow servers; health checks plus draining.
- Debug with the ladder: DNS → TCP (refused vs timeout) → TLS → HTTP.

Full note: [Day 3](../day-03-networking-for-developers.md); practice: [Day 3 practice set](../day-03-practice-problems.md).

## 5. Day 4: Docker Fundamentals
> **In one line:** understand what a Docker image really is (a stack of read-only layers, each one a tar file named by its SHA-256), what a container is (a process with a thin writable layer on top), how the build cache decides what to rebuild, and how to write a small, fast-building, well-behaved Dockerfile for a Spring Boot app with a multi-stage build and Spring Boot's layered jar.
>
> **Picture:** a shipping container: same box everywhere, layers packed in order.

- An image is read-only layers plus settings; a container is a process with a writable layer on top.
- A layer is a tar named by its SHA-256; identical layers are stored and transferred once.
- Top layer wins; a deletion is a whiteout; deleting later never shrinks the image.
- The first changed step and every step after it re-run: copy `pom.xml` and download dependencies before copying `src`.
- Multi-stage: build with Maven and JDK, ship only a JRE and the app; `COPY --from` moves the output.
- Spring Boot layered jar: `dependencies`, `spring-boot-loader`, `snapshot-dependencies`, `application`, copied in that order.
- Exec-form `ENTRYPOINT` so Java is process 1; `docker stop` is SIGTERM, then SIGKILL after 10 s.
- Exit 137 = SIGKILL (timeout or OOM), 143 = SIGTERM handled.
- The JVM reads the cgroup limit; the default heap is 25% of it; set `MaxRAMPercentage` and leave room for non-heap.
- `.dockerignore`, version tags or digests, non-root user, logs to stdout, config from the environment.

Full note: [Day 4](../day-04-docker-fundamentals.md); practice: [Day 4 practice set](../day-04-practice-problems.md).

## 6. Day 5: Docker Compose, Volumes, Networking and Image Security
> **In one line:** run a Spring Boot app with its database and cache as one Compose project; know how containers find each other by name, which ports are really open, where data survives (and where it silently disappears), how startup order and health checks work, how configuration and secrets get in, and how to make an image and a container hard to attack.
>
> **Picture:** a small office of containers that must find each other and stay locked.

- Compose = services + networks + volumes + secrets in one YAML; `docker compose up -d` starts it.
- Services find each other by name on `<project>_default`; `localhost` is the container itself.
- `ports:` opens a host port; container-to-container traffic needs none.
- `depends_on` orders starts; `condition: service_healthy` waits for a passing health check; apps should still retry.
- Health checks: interval, timeout, retries, start period (failures don't count), start interval; defaults are 30 s, 30 s, 3, 0 s, 5 s.
- Named volumes survive `down`; `down -v` deletes them; anonymous volumes aren't reattached; bind mounts are host folders.
- `${VAR:-default}`, `${VAR-default}`, `${VAR:?error}`, `${VAR:+alt}`, `$$`; shell beats `.env`.
- Secrets as files at `/run/secrets/<name>`; Spring reads them with `configtree:`.
- Harden: non-root, read-only + tmpfs, `cap_drop: [ALL]`, `no-new-privileges`, limits, digests, no privileged, no Docker socket.
- Scan in CI, fail on fixable CRITICAL/HIGH, compare versions numerically, rebuild images regularly.

Full note: [Day 5](../day-05-docker-compose-and-security.md); practice: [Day 5 practice set](../day-05-practice-problems.md).

## 7. Day 6: Kubernetes Core
> **In one line:** understand the handful of Kubernetes objects every Spring Boot service uses (Pods, Deployments and ReplicaSets, Services, Ingress, ConfigMaps and Secrets), the idea that holds them together (you declare the desired state and controllers keep making reality match it), and how labels and selectors wire everything up.
>
> **Picture:** a thermostat that keeps the room at the temperature you asked for.

- You declare desired state; controllers reconcile forever; deleting an owned pod just recreates it.
- Pod = containers sharing IP and volumes; disposable; never created bare.
- Labels tag, selectors query (`=`, `!=`, `in`, `notin`, exists, `!`); a label typo silently breaks wiring.
- Deployment → ReplicaSet per template version → Pods; rollback with `rollout undo`; 10 old ReplicaSets kept.
- maxSurge and maxUnavailable default to 25%: surge rounds up, unavailable rounds down.
- Service = stable VIP + DNS (`svc.ns.svc.cluster.local`) over *ready* matching pods; `port` vs `targetPort`.
- ClusterIP (inside), NodePort (30000–32767), LoadBalancer (cloud LB), headless (pod IPs), ExternalName (CNAME).
- Ingress: host and path rules via a controller; Prefix matches whole elements; longest wins, then Exact.
- ConfigMap/Secret as env (restart needed) or files (updated eventually, not with subPath); 1 MiB limit.
- Secrets are base64, unencrypted in etcd by default: encryption at rest, RBAC, external secret managers.

Full note: [Day 6](../day-06-kubernetes-core.md); practice: [Day 6 practice set](../day-06-practice-problems.md).

## 8. Day 7: Kubernetes in Production
> **In one line:** take a Spring Boot Deployment from "it runs" to "it survives real life": probes that tell Kubernetes the truth, CPU and memory requests and limits that schedule well and don't get the pod killed, an autoscaler that adds and removes pods sensibly, rolling updates that never drop requests, and a calm, repeatable way to debug `CrashLoopBackOff`, `OOMKilled`, `Pending` and stuck rollouts.
>
> **Picture:** a hospital ward with check-ups, beds sized to need and calm handovers.

- Startup protects slow starts; readiness controls traffic; liveness restarts stuck apps (never check dependencies).
- Probe defaults: period 10 s, timeout 1 s, failure threshold 3; reaction ≈ period × threshold.
- Requests schedule; CPU limits throttle; memory limits kill (OOMKilled, 137); set memory limit = request.
- QoS: Guaranteed, Burstable, BestEffort; evictions start with BestEffort.
- HPA: `ceil(current × metric ÷ target)`, tolerance 0.1, up at once, down after a 300 s window; CPU % of requests.
- Rollouts count only ready pods; a never-ready version stalls with old pods serving; deadline 600 s; then undo.
- Termination: endpoint removal and preStop/SIGTERM race; preStop sleep 5–10 s; grace period (30 s default) above preStop + shutdown.
- CrashLoopBackOff: 10 s doubling to 300 s, reset after 10 minutes up; read `logs --previous` and the exit code.
- Pending → describe events; ImagePullBackOff → image or registry; CreateContainerConfigError → missing ConfigMap/Secret.
- PDB for drains, spread across zones for failures, at least 2–3 replicas.

Full note: [Day 7](../day-07-kubernetes-in-production.md); practice: [Day 7 practice set](../day-07-practice-problems.md).

## 9. Day 8: CI/CD for a Spring Boot App
> **In one line:** build a pipeline that turns every push into a tested, scanned, versioned container image, and every approved change into a safe deployment: stages and their order, caching that makes it fast, gates that stop bad changes, one artifact promoted through environments, deployment strategies (rolling, blue-green, canary), pipeline security, and the four DORA metrics that tell you whether it all works.
>
> **Picture:** a factory line with inspectors and a big red stop button.

- CI = build and test every change; delivery = always releasable; deployment = released automatically.
- Order: cheap and fast first; parallel where independent; the critical path sets the duration.
- Cache downloads keyed on the pom hash; exact key, then partial matches, then restore keys; 7 days unused, 10 GB.
- Gates: tests, coverage floor and drop, fixable CRITICAL/HIGH CVEs, smoke tests; fix flaky tests.
- Build once per commit, tag by SHA, scan, sign, promote the same digest.
- Jenkins: stages, `when`, credentials, `post` (always, success, failure, fixed, regression...).
- Rolling, blue-green, canary, feature flags; canaries compare with the baseline and roll back automatically.
- Pipeline security: OIDC, least-privilege permissions, pinned actions, no secrets for forks, signed artifacts.
- Deploys wait for `rollout status` and smoke tests; rollbacks redeploy a previous digest.
- DORA: deployment frequency, lead time, change failure rate, time to restore.

Full note: [Day 8](../day-08-ci-cd.md); practice: [Day 8 practice set](../day-08-practice-problems.md).

## 10. Day 9: Cloud Fundamentals with AWS
> **In one line:** understand the AWS building blocks a Spring Boot service sits on: regions and Availability Zones, the shared responsibility model, IAM (who may do what), VPC networking (subnets, routes, security groups, network ACLs), EC2 compute and its pricing options, S3 object storage, RDS managed databases, and how they fit into a multi-AZ design.
>
> **Picture:** renting space in a huge, well-guarded building with many wings.

- Region = geographic area; AZ = isolated data centre(s) in it; spread over three AZs.
- Parallel copies multiply unavailability; components in series multiply availability.
- AWS secures the cloud; you secure what's in it (IAM, data, network rules, EC2 OS).
- IAM: default deny, explicit Deny wins, then Allow; roles with temporary credentials over keys.
- VPC: public subnet routes to an internet gateway; private uses NAT; 5 addresses reserved per subnet; /16 to /28.
- Security groups stateful allow-lists; NACLs stateless, ordered, need ephemeral-port rules.
- EC2: On-Demand, commitments for the base, Spot with a two-minute notice for interruptible work.
- S3: buckets and keys, strong consistency, 5 GB per PUT (multipart above), lifecycle tiers, Block Public Access.
- RDS: Multi-AZ synchronous standby for failover; read replicas asynchronous for reads, can lag.
- Spring Boot gets credentials from its role via the default chain; secrets from Secrets Manager.

Full note: [Day 9](../day-09-aws-cloud-fundamentals.md); practice: [Day 9 practice set](../day-09-practice-problems.md).

## 11. Day 10: Serverless and Managed Services
> **In one line:** know when to hand servers to AWS entirely: how Lambda runs your code (execution environments, cold and warm starts, concurrency, limits, Java start-up), how SQS queues and SNS topics decouple services (visibility timeouts, at-least-once delivery, dead-letter queues, fan-out with filters), how API Gateway fronts it all (throttling, timeouts, auth), and how to choose between serverless and containers for a Spring Boot team.
>
> **Picture:** a post room that staffs itself the moment letters arrive.

- Serverless: no servers to run, scale to zero, pay per use; trade control and some latency.
- Lambda: one request per environment at a time; cold start on new environments; init code runs once.
- Lambda limits: 128 MB to 10,240 MB, timeout 3 s default up to 1,800 s, 6 MB sync payload, 1,000 concurrency per Region by default.
- Concurrency = rps × duration; reserved concurrency protects and caps functions.
- SQS: visibility timeout 30 s default, retention 4 days (up to 14), 1 MiB messages, long polling up to 20 s.
- At-least-once delivery means idempotent consumers; DLQ after `maxReceiveCount`.
- SNS fans out to many subscribers with filter policies; EventBridge routes with rules and schedules.
- API Gateway: token bucket throttling, 29 s integration timeout by default, 10 MB payload, 429 means back off.
- Long work goes async (202 + job id); files go through S3.
- Choose by traffic shape, latency, duration, connections, team skills and cost; mix serverless and containers.

Full note: [Day 10](../day-10-serverless-and-managed-services.md); practice: [Day 10 practice set](../day-10-practice-problems.md).

## 12. Day 11: Infrastructure as Code with Terraform
> **In one line:** describe cloud infrastructure in versioned files instead of console clicks, and understand exactly what Terraform does with them: providers and resources, the dependency graph, the state file and why it must be remote and locked, how `plan` compares configuration, state and reality, what `apply` changes (create, update in place, replace, destroy), drift, `count` versus `for_each`, modules and environments, lifecycle rules, and running it all safely from CI.
>
> **Picture:** an architect's drawing the builders must follow exactly.

- IaC: desired infrastructure in files, reviewed and applied by a tool; declarative and idempotent.
- Building blocks: providers, resources, data sources, variables, locals, outputs, modules.
- References build the graph; independent resources run in parallel; destroy goes in reverse.
- State binds addresses to real IDs; keep it remote, encrypted, versioned, locked; it holds secrets in plain text.
- Plan = refresh + diff: `+` create, `~` update, `-/+` replace, `-` destroy; read every plan.
- Save plans with `-out` and apply that file; `-detailed-exitcode` gives 0, 1 or 2.
- Drift: revert, adopt into code, or `ignore_changes`; prevent it with read-only consoles.
- `for_each` for named things; `count` for N identical or on/off; `moved` blocks to refactor.
- Lifecycle: `create_before_destroy`, `prevent_destroy` (not a full safety net), `ignore_changes`.
- CI: plan on PR, apply the reviewed plan on merge with OIDC, nightly drift plan, one state per environment and component.

Full note: [Day 11](../day-11-infrastructure-as-code.md); practice: [Day 11 practice set](../day-11-practice-problems.md).

## 13. Day 12: Observability in the Cloud
> **In one line:** be able to answer "what is broken, where, and why" for a Spring Boot service in production: the three signals (logs, metrics, traces) and what each is good for, structured logs with trace IDs, Prometheus metric types and how `rate()` and `histogram_quantile()` really compute, cardinality, distributed tracing and context propagation, OpenTelemetry and its Collector, sampling, SLOs with error budgets and burn-rate alerts, and the AWS-native options.
>
> **Picture:** a car's dashboard, service log and dashcam together.

- Metrics for alerts and trends, logs for details, traces for paths across services.
- Golden signals: latency, traffic, errors, saturation; RED for requests, USE for resources.
- Logs: structured JSON with trace IDs, meaningful levels, no secrets, retention set.
- Counter (rate it, handles resets), gauge, histogram (buckets, `_sum`, `_count`), summary (not aggregatable).
- `histogram_quantile` interpolates linearly inside the bucket; the `+Inf` bucket clamps the answer.
- Cardinality: every label combination is a series; never IDs in labels.
- Traces: trace ID, span ID, parent; W3C `traceparent`; optimise self time.
- OpenTelemetry: SDK or agent, OTLP, Collector (receivers, processors, exporters).
- Sampling: head is blind, tail keeps errors and slow traces.
- SLO + error budget + burn-rate alerts (14.4 over 1 h and 5 m; 6 over 6 h; 1 over 3 d as a ticket).

Full note: [Day 12](../day-12-observability.md); practice: [Day 12 practice set](../day-12-practice-problems.md).

## 14. Day 13: Cloud Cost, Security and Reliability
> **In one line:** be able to run a cloud workload that is cheap enough, safe enough and up enough, and explain the trade-offs: where cloud money really goes and how to cut it (rightsizing, schedules, commitments, Spot, data transfer, logs), how to see and own costs (tags, budgets, unit cost), the security basics that stop most incidents (least privilege, no long-lived keys, secrets rotation, encryption with envelope keys, network and supply-chain controls), and reliability habits (timeouts, retries with backoff and jitter, circuit breakers, RTO and RPO, disaster-recovery strategies, game days).
>
> **Picture:** the household budget, the locks and the spare keys.

- Decide with numbers: downtime cost, acceptable data loss, sensitivity, budget.
- Biggest cost wins: turn idle things off, rightsize, endpoints instead of NAT, retention on logs and snapshots.
- On-demand for spikes, Savings Plans for the baseline only (1 or 3 years), Spot for interruptible work (two-minute notice).
- Tag everything, activate cost allocation tags, budgets on actual and forecast, unit cost.
- Identity first: SSO and MFA for people, roles for workloads, no long-lived keys, shrink to what's used.
- Secrets in a secrets store with rotation; KMS envelope encryption; TLS everywhere.
- Defence in depth: private subnets, security group references, WAF, scanned signed images, GuardDuty.
- Timeouts on every call; one retry layer with backoff and jitter; circuit breakers and bulkheads.
- RTO = downtime allowed, RPO = data loss allowed; backup and restore, pilot light, warm standby, active/active.
- Test it: restore drills, game days, blameless postmortems, Well-Architected reviews.

Full note: [Day 13](../day-13-cost-security-reliability.md); practice: [Day 13 practice set](../day-13-practice-problems.md).

## 15. Day 14: Deploying a Spring Boot Service End to End
> **In one line:** walk one real-shaped service, `orders-service` (Spring Boot 3, PostgreSQL, SQS), from a laptop to production on AWS, tying the previous thirteen days together: cloud-ready configuration, health checks and graceful shutdown, a small layered image, infrastructure in Terraform, Kubernetes manifests sized for real load, a CI/CD pipeline with GitOps, database migrations that don't break running pods, observability and cost, and the go-live review and day-2 runbook.
>
> **Picture:** a parcel's whole journey from the packing table to the doorstep.

- One image everywhere; later property sources win (files, env vars, system properties, command line); env names: dots to `_`, no dashes, upper case.
- Readiness = traffic, liveness = restart; Actuator health groups on a management port; startup probe for slow starts.
- Shutdown: `preStop` sleep, graceful shutdown (on by default), all inside the grace period (default 30 s).
- Image: JRE base, layers dependencies → loader → snapshots → application, non-root, scanned, immutable tags.
- Terraform for ECR, SQS, secrets and a Pod Identity role with only what the service needs.
- Replicas from a load test at 70%, AZ-safe, spread across zones, PDB, HPA min and max, connection budget.
- CI with OIDC builds and pushes; GitOps commit deploys; rollback is a revert.
- Migrations: expand, deploy, backfill, switch, contract after the rollback window.
- Launch with SLOs, burn-rate alerts, runbooks, dashboards, tags, budget and cost per 1,000 orders.
- Readiness review: every blocking item proven before go-live; drills after.

Full note: [Day 14](../day-14-spring-boot-end-to-end.md); practice: [Day 14 practice set](../day-14-practice-problems.md).

## 16. Numbers worth knowing
> **In one line:** defaults and limits that keep coming up, as written in the notes (checked against official docs on 2026-12-05; defaults change, so recheck before relying on one).
>
> **Picture:** the conversion table taped inside a toolbox lid.

| Topic | Number | Day |
|---|---|---|
| Exit codes | 128 + signal: 130 SIGINT, 137 SIGKILL, 143 SIGTERM | 1, 4 |
| Default umask | 022 gives files 644, folders 755 | 1 |
| CIDR | a /n has 2^(32 - n) addresses; AWS reserves 5 per subnet | 3, 9 |
| JVM DNS cache | 30 s for successful lookups by default | 3 |
| JVM heap in a container | 25% of the limit by default; set `MaxRAMPercentage` | 4 |
| `docker stop` | SIGTERM, then SIGKILL after 10 s | 4 |
| Compose health check defaults | interval 30 s, timeout 30 s, retries 3, start period 0 s | 5 |
| Rolling update defaults | maxSurge 25% (rounds up), maxUnavailable 25% (rounds down) | 6 |
| Probe defaults | period 10 s, timeout 1 s, failure threshold 3 | 7 |
| Termination grace period | 30 s default | 7, 14 |
| HPA | `ceil(current × metric ÷ target)`, tolerance 0.1, scale-down window 300 s | 7 |
| CrashLoopBackOff | 10 s doubling to 300 s | 7 |
| Spot interruption notice | two minutes | 9, 13 |
| Lambda | 128 to 10,240 MB, timeout 3 s default up to 1,800 s, 1,000 concurrency per Region by default | 10 |
| SQS | visibility 30 s default, retention 4 days (up to 14), messages up to 1 MiB, long polling up to 20 s | 10 |
| API Gateway (REST) | 29 s integration timeout by default, 10 MB payload | 10 |
| Error budget at 99.9% | 43.2 minutes per 30 days (99.95%: 21.6) | 12 |
| Burn-rate alerts | page 14.4 (1 h with 5 m), 6 (6 h with 30 m); ticket 1 (3 days) | 12 |
| Savings Plans | 1 or 3 years, a commitment per hour | 13 |
| Retry amplification | attempts per layer multiplied across layers: 3 layers × 3 attempts = 27 | 13 |

## 17. Commands to recognise
> **In one line:** the commands from the notes, grouped by job; they are listed for reference and were not run here (they touch real systems).
>
> **Picture:** the labelled hooks on a workshop wall: you know which tool hangs where.

| Job | Commands | Day |
|---|---|---|
| Who listens, what's full | `ss -ltnp`, `df -h`, `du -sh`, `free -h`, `journalctl -u name` | 1 |
| Count and rank log lines | `awk '{print $1}' file` then `sort`, `uniq -c`, `sort -rn` | 1 |
| Undo in Git | `git restore`, `git reset --soft`, `git revert`, `git reflog` | 2 |
| Find a bad commit | `git bisect start`, `git bisect run ./test.sh` | 2 |
| Debug a connection | `dig`, `nc -vz host port`, `curl -v`, `openssl s_client -connect host:443` | 3 |
| Images | `docker build`, `docker history`, `docker inspect`, `docker image ls` | 4 |
| Compose | `docker compose up -d`, `logs -f`, `ps`, `down` (add `-v` only to delete data) | 5 |
| Kubernetes basics | `kubectl get`, `describe`, `logs --previous`, `rollout status`, `rollout undo` | 6, 7 |
| Kubernetes capacity | `kubectl top pods`, `get hpa`, `get pdb`, `get events --sort-by=.lastTimestamp` | 7 |
| AWS identity and network | `aws sts get-caller-identity`, `aws ec2 describe-security-groups` | 9 |
| Queues | `aws sqs get-queue-attributes` (depth, age), redrive from the DLQ | 10 |
| Terraform | `fmt -check`, `init`, `plan -out=f`, `apply f`, `state list`, `plan -detailed-exitcode` | 11 |
| Costs | `aws ce get-cost-and-usage` grouped by tag | 13 |
| GitOps | `argocd app history`, `argocd app sync` | 14 |

## 18. Decision guides
> **In one line:** the choices interviews ask about, each with the rule that decides it.
>
> **Picture:** signposts at the junctions where people usually take the wrong road.

| Choice | Pick the first when | Pick the second when | Day |
|---|---|---|---|
| Merge or rebase | the branch is shared | it's your own unpushed work | 2 |
| L4 or L7 load balancer | any TCP, lowest overhead | routing by host or path, TLS termination, HTTP health checks | 3 |
| Named volume or bind mount | data the container owns (databases) | live-editing code locally | 5 |
| Readiness or liveness | the question is "send me traffic?" | the question is "am I stuck?" | 7 |
| Rolling or canary | low-risk, well-tested change | risky change, need automatic analysis and abort | 8 |
| Security group or NACL | normal resource-level allow rules | a subnet-wide deny is needed | 9 |
| Lambda or containers | spiky, short, event-driven work | steady high load, long requests, many connections | 10 |
| `count` or `for_each` | N identical copies or on/off | named, distinct things | 11 |
| Head or tail sampling | cheap, simple, volume control | must keep errors and slow traces | 12 |
| On-demand, Savings Plan or Spot | spiky or unknown | steady baseline / interruptible work | 13 |
| Pilot light or warm standby | RTO of tens of minutes is fine | RTO of minutes is needed | 13 |
| Expand-contract or one-step change | always for live schemas | never on a running system | 14 |

---

**Next:** the [scenario bank](cloud-devops-scenarios.md), then the [revision plan](revision-plan.md).
