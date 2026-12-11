# Cloud and DevOps Scenario Bank

**Goal:** practise answering real situations out loud, the way interviews and on-call shifts ask them: 210 scenarios, 14 from each day's note (sections 14) plus 14 new ones that cross several days. Read the question, say your first three steps, then open the answer.

## How to use this bank
> **In one line:** pick ten at random each session, answer aloud in under a minute each, and mark the ones you missed for the revision plan.
>
> **Picture:** a deck of incident cards shuffled before each practice round.

- **Format:** each scenario has a number, the day it comes from, the situation, and a hidden answer listing the steps in order.
- **Scoring:** full marks when your first step matches (usually: get evidence, stop the damage) and the cause is right; half when the cause is right but the order is wrong.
- **Source:** scenarios 1 to 196 are copied from the day notes (so the answers match what you studied); 197 to 210 are new and mix several days.
- **Days:** [Day 1](#day-1-scenarios), [Day 2](#day-2-scenarios), [Day 3](#day-3-scenarios), [Day 4](#day-4-scenarios), [Day 5](#day-5-scenarios), [Day 6](#day-6-scenarios), [Day 7](#day-7-scenarios), [Day 8](#day-8-scenarios), [Day 9](#day-9-scenarios), [Day 10](#day-10-scenarios), [Day 11](#day-11-scenarios), [Day 12](#day-12-scenarios), [Day 13](#day-13-scenarios), [Day 14](#day-14-scenarios), [Cross-day](#cross-day-scenarios).

## Day 1 scenarios
> **In one line:** Linux Essentials for Developers: situations from [Day 1](../day-01-linux-essentials.md), answered with the steps from that note.
>
> **Picture:** a server room at night: something is slow, full or stuck, and you have a terminal.

**S001 (Day 1).** The service won't start: `Permission denied` reading `application.properties`.

<details><summary>Answer</summary>

Check `ls -l` on the file and every folder above it; the service user needs `r` on the file and `x` on each folder. Fix with the right group and 640, not 777.

</details>

**S002 (Day 1).** After a deploy, port 8080 is in use.

<details><summary>Answer</summary>

The old process didn't stop. Find its PID with `ss -ltnp`, check it with `ps -p PID -o pid,cmd`, SIGTERM it and wait; then fix why it didn't stop (it was started by hand, outside systemd).

</details>

**S003 (Day 1).** Users see errors during every deploy.

<details><summary>Answer</summary>

The app is killed with SIGKILL or the stop timeout is shorter than in-flight requests. Use SIGTERM, Spring's graceful shutdown and a `TimeoutStopSec=` longer than the phase timeout; remove the instance from the load balancer first (Day 3).

</details>

**S004 (Day 1).** `systemctl status` says `failed (Result: start-limit-hit)`.

<details><summary>Answer</summary>

It crash-looped past the rate limit. Read `journalctl -u shop -n 100` for the first error, fix the cause, then `systemctl reset-failed shop` and start it.

</details>

**S005 (Day 1).** The app logs nothing after a restart.

<details><summary>Answer</summary>

Check whether it logs to a file or the journal; check the working directory and that the user can write the logs folder; check `journalctl -u`.

</details>

**S006 (Day 1).** Error rate spiked at 10:05. Which endpoint?

<details><summary>Answer</summary>

`awk '$6 >= 500 {print $4}' access.log | sort | uniq -c | sort -rn` around that time; then read the app log near the first error with `grep -B 5 -A 20`.

</details>

**S007 (Day 1).** The disk filled up overnight.

<details><summary>Answer</summary>

`df -h`, then `du -sh /var/log/* /opt/shop/*`; usually an unrotated log or a debug level left on. Compress or remove old rotated files, fix rotation and the log level, add a disk alert.

</details>

**S008 (Day 1).** You deleted a 20 GB log but `df` still shows the disk full.

<details><summary>Answer</summary>

The app still holds the file open. Restart the app cleanly (or truncate next time); `lsof +L1` lists deleted-but-open files.

</details>

**S009 (Day 1).** A script "succeeded" but did nothing.

<details><summary>Answer</summary>

A command in the middle failed and the script carried on. Add `set -euo pipefail`, check exit codes, and log each step.

</details>

**S010 (Day 1).** The service runs in a terminal but not under systemd.

<details><summary>Answer</summary>

Different environment: no `.bashrc` variables, a different working directory and user. Put settings in `EnvironmentFile=`, set `WorkingDirectory=`, and use absolute paths in `ExecStart=`.

</details>

**S011 (Day 1).** A process shows as `<defunct>`.

<details><summary>Answer</summary>

It's a zombie: finished, waiting for its parent to read its exit code. Fix the parent (it must wait for children); killing the zombie does nothing.

</details>

**S012 (Day 1).** The machine is slow; load average is 20 on 4 CPUs.

<details><summary>Answer</summary>

Use `top` to see whether it's CPU (high `%us`), waiting on disk (high `wa`), or many blocked threads; find the PID responsible before restarting anything.

</details>

**S013 (Day 1).** The app works on the server but not from your laptop.

<details><summary>Answer</summary>

It binds `127.0.0.1`, or a firewall or security group blocks the port. Check `ss -ltn` for the bound address, then the network path (Day 3).

</details>

**S014 (Day 1).** Exit code 143 makes systemd mark your app as failed after every stop.

<details><summary>Answer</summary>

That's the JVM reporting SIGTERM; add `SuccessExitStatus=143` so a normal stop counts as clean.

</details>

## Day 2 scenarios
> **In one line:** Git Deep Dive: situations from [Day 2](../day-02-git-deep-dive.md), answered with the steps from that note.
>
> **Picture:** a shared notebook where several people write and someone tore out a page.

**S015 (Day 2).** You pushed an API key to a public repository.

<details><summary>Answer</summary>

Rotate the key immediately (assume it's stolen); then remove it from history if needed with a history-rewrite tool, tell the team to re-clone, and add secret scanning so it can't happen again.

</details>

**S016 (Day 2).** A teammate force-pushed and your commits disappeared from the remote.

<details><summary>Answer</summary>

Your local branch or reflog still has them: push them back to a branch, then agree on protected branches and `--force-with-lease`.

</details>

**S017 (Day 2).** Your feature branch is 3 weeks old and the merge has 40 conflicts.

<details><summary>Answer</summary>

Merge main into it in steps (or rebase if it's only yours), resolve with diff3, run tests; next time keep branches short and merge main weekly.

</details>

**S018 (Day 2).** A release branch needs one fix that's already on main.

<details><summary>Answer</summary>

`git cherry-pick -x <fix id>` onto the release branch, run CI, tag a patch release.

</details>

**S019 (Day 2).** Production broke after a deploy of 25 commits.

<details><summary>Answer</summary>

Revert the merge (or roll back the deploy) first; then `git bisect run` with a failing test to find the commit.

</details>

**S020 (Day 2).** `git pull` keeps creating "Merge branch 'main' of ..." commits.

<details><summary>Answer</summary>

Use `git pull --rebase` (or set `pull.rebase=true`) for your unpushed local commits.

</details>

**S021 (Day 2).** You committed on a detached HEAD and then switched branches.

<details><summary>Answer</summary>

`git reflog` to find the commit, `git switch -c rescue <id>`.

</details>

**S022 (Day 2).** The merge was clean but the build fails.

<details><summary>Answer</summary>

A semantic conflict: one side renamed or changed something the other side uses. Fix on main; make CI build the merge result before merging.

</details>

**S023 (Day 2).** The repository is 4 GB because someone committed build artifacts.

<details><summary>Answer</summary>

Remove them, add `.gitignore`, and if size matters rewrite history (coordinated with everyone); store artifacts in an artifact repository (Day 8).

</details>

**S024 (Day 2).** Two people resolve the same conflict differently in parallel PRs.

<details><summary>Answer</summary>

Agree on the intended behaviour, merge one, rebase or merge the other on top, and add a test that pins the behaviour.

</details>

**S025 (Day 2).** You need to undo a merge on main that's already pushed.

<details><summary>Answer</summary>

`git revert -m 1 <merge id>`; remember that re-merging the same branch later needs reverting the revert.

</details>

**S026 (Day 2).** Code review is slow because PRs have 2,000 changed lines.

<details><summary>Answer</summary>

Split work into small PRs behind a feature flag; stack PRs if needed.

</details>

**S027 (Day 2).** Someone amended a commit that was already pushed, and now everyone's history diverges.

<details><summary>Answer</summary>

The amended commit has a new id. If nobody built on it yet, the author force-pushes with lease and others reset to the remote; otherwise revert instead of rewriting.

</details>

**S028 (Day 2).** You want to see who changed a line and why.

<details><summary>Answer</summary>

`git blame -L 40,60 File.java`, then `git show <id>` for the full commit and its message; `git log -S 'text'` finds when a string appeared or disappeared.

</details>

## Day 3 scenarios
> **In one line:** Networking for Developers: situations from [Day 3](../day-03-networking-for-developers.md), answered with the steps from that note.
>
> **Picture:** a parcel that never arrived: was it the address, the road, the door or the person?.

**S029 (Day 3).** After a DNS change, half the users still reach the old server an hour later.

<details><summary>Answer</summary>

Their resolvers cached the old record for its TTL (3,600 s). Wait it out or keep the old server forwarding; next time lower the TTL a day before.

</details>

**S030 (Day 3).** The app gets `Connect timed out` to the database after a network change.

<details><summary>Answer</summary>

Packets are being dropped: check the security group or firewall allows the app's address range on 5432, then routes; `nc -zv db 5432` from the app host.

</details>

**S031 (Day 3).** Calls to a partner API fail with `PKIX path building failed`.

<details><summary>Answer</summary>

The partner's server doesn't send its intermediate certificate, or uses a private CA. Check with `openssl s_client -showcerts`; ask them to fix the chain, or import their CA into your trust store.

</details>

**S032 (Day 3).** Your site went down at midnight with certificate errors.

<details><summary>Answer</summary>

The certificate expired. Renew it now; set up automatic renewal and alerts at 30 and 7 days.

</details>

**S033 (Day 3).** Users get 504s on report downloads.

<details><summary>Answer</summary>

The report takes 70 s but the load balancer's idle timeout is 60 s. Make the report asynchronous (start it, poll or email the result) rather than raising every timeout.

</details>

**S034 (Day 3).** Logs show every request coming from 10.0.3.7.

<details><summary>Answer</summary>

That's the load balancer. Enable forwarded headers (`server.forward-headers-strategy`) and log `X-Forwarded-For`'s client entry appended by your own proxy.

</details>

**S035 (Day 3).** One instance of five is slow and p99 latency doubled.

<details><summary>Answer</summary>

With round robin it keeps receiving a fifth of the traffic. Switch to least outstanding requests, and make the health check fail when the instance is unhealthy; investigate the instance (GC, disk, noisy neighbour).

</details>

**S036 (Day 3).** A service makes thousands of short HTTP calls and starts failing with `Cannot assign requested address`.

<details><summary>Answer</summary>

Ephemeral ports are exhausted by connections in TIME_WAIT. Reuse connections with a pooled client and keep-alive.

</details>

**S037 (Day 3).** The first request after a quiet night fails, then everything works.

<details><summary>Answer</summary>

The pooled connection was silently dropped by a NAT or load balancer idle timeout. Lower the pool's idle timeout below it, or enable validation or TCP keep-alive.

</details>

**S038 (Day 3).** During deploys, a few requests get 502.

<details><summary>Answer</summary>

Instances stop before the load balancer stops sending them traffic. Use draining plus graceful shutdown, and make readiness fail first.

</details>

**S039 (Day 3).** After a failover the app keeps calling the old database address.

<details><summary>Answer</summary>

The JVM or a driver cached the DNS answer too long. Keep `networkaddress.cache.ttl` short (it's 30 s by default without a security manager) and check the driver's own caching.

</details>

**S040 (Day 3).** Redirects send users from HTTPS to HTTP.

<details><summary>Answer</summary>

The app behind a TLS-terminating proxy thinks requests are HTTP. Pass `X-Forwarded-Proto` and enable forwarded-header handling in Spring.

</details>

**S041 (Day 3).** Your app works from inside the VPC but not from the internet.

<details><summary>Answer</summary>

It's in a private subnet, or no public load balancer or route exists, or the security group only allows internal ranges. Trace the path: public DNS → public load balancer → target group → instance (Day 9).

</details>

**S042 (Day 3).** A new service in Kubernetes can't reach `orders`.

<details><summary>Answer</summary>

Check the service name and namespace (`orders.<namespace>.svc.cluster.local`), that the service has endpoints (ready pods), and network policies (Day 6).

</details>

## Day 4 scenarios
> **In one line:** Docker Fundamentals: situations from [Day 4](../day-04-docker-fundamentals.md), answered with the steps from that note.
>
> **Picture:** a shipping container that won't open, is too heavy, or arrives empty.

**S043 (Day 4).** Every CI build takes 4 minutes even for a one-line change.

<details><summary>Answer</summary>

The Dockerfile copies everything before `mvn package`, so the dependency download never caches. Copy `pom.xml`, run `dependency:go-offline`, then copy `src`; add a `.dockerignore`.

</details>

**S044 (Day 4).** The image is 900 MB.

<details><summary>Answer</summary>

It's single-stage with Maven, the JDK and `~/.m2`. Use a multi-stage build with a JRE base; check `docker history` for big layers such as a download deleted in a later step.

</details>

**S045 (Day 4).** Containers take exactly 10 seconds to stop and logs show no shutdown messages.

<details><summary>Answer</summary>

Java never got SIGTERM: shell-form `ENTRYPOINT` or a start script without `exec`. Switch to exec form or `exec java ...`.

</details>

**S046 (Day 4).** Pods restart with exit code 137 and `OOMKilled: true`, but the heap graph looks fine.

<details><summary>Answer</summary>

Heap plus non-heap exceeds the limit. Lower `MaxRAMPercentage` or raise the limit; measure non-heap with Native Memory Tracking.

</details>

**S047 (Day 4).** The app uses only a quarter of a 4 GiB container and GC runs constantly.

<details><summary>Answer</summary>

Default `MaxRAMPercentage` of 25% gives a 1 GiB heap. Set it to 70–75%.

</details>

**S048 (Day 4).** A security review finds an AWS key in an old image layer.

<details><summary>Answer</summary>

It was copied in and deleted later, but the layer keeps it. Rotate the key at once, rebuild without it, delete the old image tags, and use run-time injection or BuildKit secret mounts.

</details>

**S049 (Day 4).** Production runs a different build than you expected.

<details><summary>Answer</summary>

Someone pushed a new `latest`. Deploy immutable version or commit tags (or digests) and make registries refuse tag overwrites.

</details>

**S050 (Day 4).** `docker run -p 8080:8080` works for the container but curl from the host gets "connection reset".

<details><summary>Answer</summary>

The app inside listens on `127.0.0.1`. Bind to `0.0.0.0` (check `server.address`).

</details>

**S051 (Day 4).** A few requests fail with 502 at every deploy.

<details><summary>Answer</summary>

Containers are killed mid-request: the grace period is shorter than the slowest request, or SIGTERM doesn't arrive. Use exec form, Spring graceful shutdown, and a longer grace period (`--stop-timeout`, later `terminationGracePeriodSeconds`).

</details>

**S052 (Day 4).** Building the image sends a 2 GB context and takes ages before the first step.

<details><summary>Answer</summary>

`.git` and `target` are in the context. Add a `.dockerignore`.

</details>

**S053 (Day 4).** The build fails with "Could not resolve dependencies" for a private Maven repository.

<details><summary>Answer</summary>

The build stage has no credentials. Pass them with a BuildKit secret mount (`RUN --mount=type=secret,id=m2,target=/root/.m2/settings.xml mvn ...`), not `ARG` or `COPY`.

</details>

**S054 (Day 4).** The image works on your laptop (Apple silicon) but fails on the servers with "exec format error".

<details><summary>Answer</summary>

It was built for arm64 and the servers are amd64. Build for the right platform (`docker buildx build --platform linux/amd64`) or publish a multi-platform image.

</details>

**S055 (Day 4).** After a base image update, a native library crashes on startup.

<details><summary>Answer</summary>

The new base switched to Alpine (musl) or dropped a package. Pin the base version, test base updates in CI, and choose a glibc-based image if native libraries need it.

</details>

**S056 (Day 4).** A container's disk keeps growing until the node fills up.

<details><summary>Answer</summary>

The app writes logs to a file inside the container's writable layer. Log to stdout and let the platform collect logs; use volumes for real data (Day 5).

</details>

## Day 5 scenarios
> **In one line:** Docker Compose, Volumes, Networking and Image Security: situations from [Day 5](../day-05-docker-compose-and-security.md), answered with the steps from that note.
>
> **Picture:** a small office with several machines that must find each other and stay locked.

**S057 (Day 5).** `docker compose up` and the app crashes with "Connection to localhost:5432 refused".

<details><summary>Answer</summary>

The JDBC URL points at the app container itself. Use `jdbc:postgresql://db:5432/shop`.

</details>

**S058 (Day 5).** The app crashes on the first `up`, then works when restarted.

<details><summary>Answer</summary>

It started before PostgreSQL was ready. Add a `pg_isready` health check with a start period and `condition: service_healthy`; keep connection retries in the app.

</details>

**S059 (Day 5).** After `docker compose down` and `up`, the local database is empty.

<details><summary>Answer</summary>

The data was in an anonymous volume (or the container layer). Declare a named volume for `/var/lib/postgresql/data`.

</details>

**S060 (Day 5).** A teammate ran `down -v` and lost the seeded test data.

<details><summary>Answer</summary>

Named volumes were deleted. Make seeding repeatable (a migration or seed job with `service_completed_successfully`) and back up volumes that matter.

</details>

**S061 (Day 5).** The database password changed in `.env` but PostgreSQL still accepts only the old one.

<details><summary>Answer</summary>

The image applies `POSTGRES_PASSWORD` only when initialising an empty volume. Change it with `ALTER USER`, or recreate the volume on purpose.

</details>

**S062 (Day 5).** `docker compose up` fails: "port is already allocated".

<details><summary>Answer</summary>

Another project or a local PostgreSQL uses the host port. Change the host side (`15432:5432`) or stop the other service.

</details>

**S063 (Day 5).** A security audit finds the staging database reachable from the internet.

<details><summary>Answer</summary>

The Compose file publishes `5432:5432`, which binds every interface. Remove `ports:` (the app reaches it over the network) or bind to `127.0.0.1`; check firewall rules too.

</details>

**S064 (Day 5).** `docker inspect` on a production container shows the database password.

<details><summary>Answer</summary>

It was set with `environment:`. Move it to a secret file read by Spring's config tree or the start script; rotate the exposed password.

</details>

**S065 (Day 5).** CI fails because the scanner found a CRITICAL CVE in `jackson-databind`.

<details><summary>Answer</summary>

Find the fixed version, upgrade (often by bumping the Spring Boot patch version), rebuild and rescan; if no fix exists, assess reachability, mitigate, and record a time-limited exception.

</details>

**S066 (Day 5).** The app fails after adding `read_only: true` with "Unable to create tempDir".

<details><summary>Answer</summary>

Tomcat needs a writable temporary directory. Add `tmpfs: [/tmp]` (and any other path the app writes to).

</details>

**S067 (Day 5).** A container can still `ping` and change file ownership after hardening.

<details><summary>Answer</summary>

Capabilities weren't dropped. Add `cap_drop: [ALL]` and add back only what's proven necessary.

</details>

**S068 (Day 5).** The same tag deployed on two servers behaves differently.

<details><summary>Answer</summary>

The tag was overwritten between pulls. Deploy by digest, make the registry's tags immutable, and record which digest runs where.

</details>

**S069 (Day 5).** A container on Linux can't reach a service running on the host at `host.docker.internal`.

<details><summary>Answer</summary>

That name exists by default only on Docker Desktop. Add `extra_hosts: ["host.docker.internal:host-gateway"]`.

</details>

**S070 (Day 5).** Writing to a bind-mounted folder fails with "permission denied" in a non-root container.

<details><summary>Answer</summary>

The container's uid doesn't own the host folder. Set `user:` to the folder owner's uid, change the folder owner, or use a named volume.

</details>

## Day 6 scenarios
> **In one line:** Kubernetes Core: situations from [Day 6](../day-06-kubernetes-core.md), answered with the steps from that note.
>
> **Picture:** a thermostat that keeps fixing the room, if only it is set right.

**S071 (Day 6).** The Service exists, pods are Running, but calls through the Service fail.

<details><summary>Answer</summary>

Check EndpointSlices: empty means the selector doesn't match the pod labels or the pods aren't ready; non-empty means check `targetPort` against the container port.

</details>

**S072 (Day 6).** You deleted a misbehaving pod and an identical one appeared.

<details><summary>Answer</summary>

The ReplicaSet replaced it. Fix the cause (image, config) in the Deployment; to stop it entirely scale the Deployment to 0.

</details>

**S073 (Day 6).** New pods show `ImagePullBackOff`.

<details><summary>Answer</summary>

The image name or tag is wrong, or the node can't authenticate to the registry. Check `kubectl describe pod` events; fix the tag or add `imagePullSecrets` / node registry permissions.

</details>

**S074 (Day 6).** A teammate scaled to 10 by hand during a sale; the next deploy put it back to 3.

<details><summary>Answer</summary>

The YAML still says 3. Keep replicas in Git or let an HPA own them (Day 7) and drop `replicas` from the applied file.

</details>

**S075 (Day 6).** The app still uses the old feature flag after the ConfigMap changed.

<details><summary>Answer</summary>

It's read from an environment variable. Restart the Deployment (`kubectl rollout restart`) or use a config-hash annotation; for live reload, mount as a file and re-read it.

</details>

**S076 (Day 6).** The database password "looks right" but the app can't log in.

<details><summary>Answer</summary>

The Secret was created from `echo`, which added a newline. Recreate with `printf` or `stringData`.

</details>

**S077 (Day 6).** `/orders` works through the Ingress but `/orders-v2` goes to the frontend.

<details><summary>Answer</summary>

`Prefix` matches whole path elements, so `/orders` doesn't match `/orders-v2`. Add a rule for `/orders-v2`.

</details>

**S078 (Day 6).** The Ingress has rules but returns 404 for everything.

<details><summary>Answer</summary>

No controller handles its class. Check `ingressClassName` and that the controller is running and watching this namespace.

</details>

**S079 (Day 6).** A security review finds database passwords readable by many developers.

<details><summary>Answer</summary>

They can read Secrets (or create pods) in the namespace. Tighten RBAC, enable encryption at rest, and move to a secret manager with the External Secrets Operator.

</details>

**S080 (Day 6).** A service in namespace `payments` can't resolve `orders`.

<details><summary>Answer</summary>

Short names only work within the same namespace. Use `orders.shop` or `orders.shop.svc.cluster.local`.

</details>

**S081 (Day 6).** After a deploy, half the traffic gets errors.

<details><summary>Answer</summary>

The new pods became ready before they could really serve (or have a bug). `kubectl rollout undo`, then fix the readiness probe and the bug (Day 7).

</details>

**S082 (Day 6).** You need a database's managed hostname to look like an in-cluster Service.

<details><summary>Answer</summary>

Create a Service of type ExternalName pointing at it, so apps use `db.shop` and the target can change without app changes.

</details>

**S083 (Day 6).** Changing the Deployment's selector to add a label fails.

<details><summary>Answer</summary>

The selector is immutable in `apps/v1`. Create a new Deployment with the new selector, move traffic, delete the old one.

</details>

**S084 (Day 6).** Somebody ran `kubectl apply` against production thinking it was staging.

<details><summary>Answer</summary>

Always check `kubectl config current-context`; use separate clusters or contexts with clear names, restrict production access, and deploy through CI or GitOps rather than laptops.

</details>

## Day 7 scenarios
> **In one line:** Kubernetes in Production: situations from [Day 7](../day-07-kubernetes-in-production.md), answered with the steps from that note.
>
> **Picture:** a busy restaurant kitchen where cooks get sick, ovens fill and orders pile up.

**S085 (Day 7).** A new service goes into CrashLoopBackOff only in the cluster; logs show it was still starting.

<details><summary>Answer</summary>

The liveness probe kills it before startup finishes. Add a startup probe (for example 30 × 10 s) and keep liveness strict.

</details>

**S086 (Day 7).** Every pod restarted at once during a 30-second database failover.

<details><summary>Answer</summary>

The liveness probe included the database. Remove dependencies from liveness; keep them, if at all, in readiness.

</details>

**S087 (Day 7).** Pods are OOMKilled every few hours at a 1 GiB limit.

<details><summary>Answer</summary>

Heap plus non-heap exceeds it, or memory leaks. Check `MaxRAMPercentage`, Native Memory Tracking, thread counts; raise the limit or reduce heap; fix leaks.

</details>

**S088 (Day 7).** p99 latency is poor although average CPU is 30%.

<details><summary>Answer</summary>

CPU throttling from a low CPU limit during bursts (check `container_cpu_cfs_throttled_periods_total`). Raise or remove the CPU limit; keep requests.

</details>

**S089 (Day 7).** A new pod stays Pending with "Insufficient cpu" although the cluster looks half empty.

<details><summary>Answer</summary>

Requests are fragmented across nodes, or requests are inflated. Right-size requests; let the cluster autoscaler add nodes.

</details>

**S090 (Day 7).** The HPA never scales although traffic doubled.

<details><summary>Answer</summary>

It has no CPU requests to compute utilisation, or metrics-server is missing, or `maxReplicas` is reached. `kubectl describe hpa` shows which.

</details>

**S091 (Day 7).** After a traffic spike the HPA keeps 10 pods for five minutes.

<details><summary>Answer</summary>

That's the default scale-down stabilisation window. Fine for cost in most cases; shorten it with `behavior.scaleDown.stabilizationWindowSeconds` if needed.

</details>

**S092 (Day 7).** Each deploy causes a handful of 502s.

<details><summary>Answer</summary>

Pods stop accepting before endpoints are updated. Add a preStop sleep of 5–10 s, graceful shutdown, and a grace period longer than both.

</details>

**S093 (Day 7).** A deploy "succeeded" in CI but users see errors from the new version.

<details><summary>Answer</summary>

CI didn't wait for rollout status and readiness passed although the app was broken. Make readiness meaningful, gate CI on `rollout status`, add smoke tests and automatic undo.

</details>

**S094 (Day 7).** A rollout hangs with one new pod not ready for ten minutes.

<details><summary>Answer</summary>

The new version fails readiness. Read its events and logs, `kubectl rollout undo`, fix and redeploy; old pods kept serving thanks to `maxUnavailable: 0`.

</details>

**S095 (Day 7).** A cluster upgrade is stuck draining a node.

<details><summary>Answer</summary>

A PDB with `minAvailable` equal to the replica count blocks eviction. Scale up first or relax the PDB to allow one disruption.

</details>

**S096 (Day 7).** All replicas went down when one zone failed.

<details><summary>Answer</summary>

They were all scheduled in one zone. Add topology spread constraints across zones and enough replicas.

</details>

**S097 (Day 7).** A pod shows `CreateContainerConfigError`.

<details><summary>Answer</summary>

It references a Secret or ConfigMap key that doesn't exist (often a typo or a different namespace). Create it or fix the reference.

</details>

**S098 (Day 7).** The app takes 2 minutes to start under a 500m CPU limit but 25 s on a laptop.

<details><summary>Answer</summary>

CPU throttling during JIT and class loading. Give more CPU at startup (higher limit or none), use CDS/AOT caching, and size the startup probe for the real time.

</details>

## Day 8 scenarios
> **In one line:** CI/CD for a Spring Boot App: situations from [Day 8](../day-08-ci-cd.md), answered with the steps from that note.
>
> **Picture:** a factory line where a station jams or a faulty part slips through.

**S099 (Day 8).** The pipeline takes 25 minutes and developers batch changes.

<details><summary>Answer</summary>

Map the critical path; run static analysis, integration tests and the image build in parallel; cache `~/.m2`; split slow integration tests; target under 10 minutes for a PR.

</details>

**S100 (Day 8).** Production broke although staging passed; the production image was built separately.

<details><summary>Answer</summary>

Builds differed (a new base image or dependency). Build once, promote the digest, and pin base images.

</details>

**S101 (Day 8).** A test fails one run in ten.

<details><summary>Answer</summary>

Quarantine it with a ticket and owner, find the cause (time zones, ordering, shared database rows, sleeps), fix it, and track flaky-test counts.

</details>

**S102 (Day 8).** A deploy reported success but users got errors for 20 minutes.

<details><summary>Answer</summary>

The pipeline didn't wait for the rollout or verify the app. Gate on `rollout status`, smoke tests, and canary metrics with automatic rollback.

</details>

**S103 (Day 8).** An AWS access key from CI secrets appeared on a paste site.

<details><summary>Answer</summary>

Revoke it at once, check CloudTrail for misuse, switch to OIDC federation with a scoped role, and scan repos for other secrets.

</details>

**S104 (Day 8).** A popular third-party action was compromised and printed secrets.

<details><summary>Answer</summary>

Rotate exposed secrets, pin all actions to commit SHAs, restrict permissions, and review action updates through Dependabot PRs.

</details>

**S105 (Day 8).** Two pushes to main in quick succession deploy out of order.

<details><summary>Answer</summary>

Add a `concurrency` group so runs per branch queue (or cancel older ones), and deploy by commit order.

</details>

**S106 (Day 8).** Coverage fell from 85% to 70% over a year without anyone noticing.

<details><summary>Answer</summary>

Add a gate on both an absolute floor and a maximum drop versus main on every PR.

</details>

**S107 (Day 8).** The canary aborts on almost every release.

<details><summary>Answer</summary>

The threshold reacts to noise: too little traffic per step or too short windows. Increase step duration or minimum traffic, compare the same windows, use relative and absolute thresholds together.

</details>

**S108 (Day 8).** Production deploys need a manager's approval and take two days.

<details><summary>Answer</summary>

Lead time is dominated by waiting. Replace manual approval with automated gates plus canaries for low-risk changes; keep approvals for high-risk ones.

</details>

**S109 (Day 8).** A Jenkins server with 120 outdated plugins fails after an update.

<details><summary>Answer</summary>

Pin plugin versions, keep Jenkins configuration as code, test upgrades on a copy, or move to a managed CI service.

</details>

**S110 (Day 8).** A pull request from a fork tried to read secrets.

<details><summary>Answer</summary>

`pull_request` workflows from forks get no secrets; make sure no `pull_request_target` workflow checks out and runs the fork's code.

</details>

**S111 (Day 8).** The cache restores but builds still download everything.

<details><summary>Answer</summary>

The key includes something that changes every run (a timestamp) or the path is wrong. Key on `hashFiles('**/pom.xml')`, cache `~/.m2/repository`.

</details>

**S112 (Day 8).** Rollbacks take 30 minutes because the pipeline rebuilds the old version.

<details><summary>Answer</summary>

Keep previous images and manifests; roll back by redeploying the previous digest (or `rollout undo`, or a Git revert with GitOps), in minutes.

</details>

## Day 9 scenarios
> **In one line:** Cloud Fundamentals with AWS: situations from [Day 9](../day-09-aws-cloud-fundamentals.md), answered with the steps from that note.
>
> **Picture:** a rented building where keys, doors and rooms can be set up wrong.

**S113 (Day 9).** An access key was pushed to a public GitHub repository.

<details><summary>Answer</summary>

Deactivate and delete it at once, check CloudTrail for what it did, remove any resources it created, rotate related secrets, then replace keys with roles or SSO and add secret scanning.

</details>

**S114 (Day 9).** The app gets `AccessDenied` on `s3:ListBucket` although the policy allows `orders-reports/*`.

<details><summary>Answer</summary>

ListBucket is a bucket action; it needs the bucket ARN `arn:aws:s3:::orders-reports`. Add that resource (or use the policy simulator to see which statement is missing).

</details>

**S115 (Day 9).** An app in a private subnet can't download from the internet.

<details><summary>Answer</summary>

Check the route table has `0.0.0.0/0` to a NAT gateway in a public subnet, the NAT's subnet routes to the internet gateway, and security groups and NACLs allow outbound and return traffic.

</details>

**S116 (Day 9).** Clients time out on HTTPS although the security group allows 443.

<details><summary>Answer</summary>

Check the network ACLs: outbound replies to ephemeral ports 1024 to 65535 must be allowed (NACLs are stateless), and the ALB's subnets must be public.

</details>

**S117 (Day 9).** One AZ had an outage and the service went down.

<details><summary>Answer</summary>

All instances or the database were in that AZ. Spread the Auto Scaling group across three AZs with capacity to lose one, and turn on RDS Multi-AZ.

</details>

**S118 (Day 9).** A user updates their profile and still sees the old one.

<details><summary>Answer</summary>

Reads go to a lagging read replica. Route their reads to the primary for a short window, or read critical data from the primary.

</details>

**S119 (Day 9).** The EKS cluster runs out of IP addresses.

<details><summary>Answer</summary>

Pods take VPC addresses and the private subnets are too small. Add larger subnets (or a secondary CIDR) and plan /19 or /20 private subnets next time.

</details>

**S120 (Day 9).** An S3 bucket of customer exports was found public.

<details><summary>Answer</summary>

Turn on Block Public Access for the bucket and account, check access logs and CloudTrail for downloads, notify per policy, and serve exports through short presigned URLs instead.

</details>

**S121 (Day 9).** The monthly bill doubled.

<details><summary>Answer</summary>

Use Cost Explorer by service and tag: common culprits are NAT data processing (add VPC endpoints for S3 and ECR), idle instances, unattached EBS volumes, old snapshots and logs without retention.

</details>

**S122 (Day 9).** The database failed over and the app kept erroring for 10 minutes.

<details><summary>Answer</summary>

The JVM cached the old IP and the pool kept dead connections. Lower the DNS cache TTL, enable connection validation, and test failover regularly with a reboot-with-failover.

</details>

**S123 (Day 9).** The team wants SSH access to production instances.

<details><summary>Answer</summary>

Use Systems Manager Session Manager (no open port 22, logged sessions, IAM-controlled) and immutable instances replaced by deploys instead of hand-fixed.

</details>

**S124 (Day 9).** Spot instances keep getting interrupted and requests fail.

<details><summary>Answer</summary>

Diversify instance types and AZs, keep On-Demand or committed capacity for the base, handle the two-minute notice with graceful shutdown, and drain from the load balancer.

</details>

**S125 (Day 9).** Developers share one AWS account for dev and prod.

<details><summary>Answer</summary>

Move to AWS Organizations with separate accounts per environment, SSO roles per account and SCP guardrails; prod access becomes rare and audited.

</details>

**S126 (Day 9).** Compliance requires customer data to stay in India.

<details><summary>Answer</summary>

Choose an Indian Region (for example `ap-south-1`), restrict other Regions with an SCP, check where backups, replicas and logs go, and document it.

</details>

## Day 10 scenarios
> **In one line:** Serverless and Managed Services: situations from [Day 10](../day-10-serverless-and-managed-services.md), answered with the steps from that note.
>
> **Picture:** a post room that is either idle or flooded, and letters sometimes arrive twice.

**S127 (Day 10).** Customers were charged twice during a slow period.

<details><summary>Answer</summary>

The payment consumer took longer than the visibility timeout, so a second consumer processed the same message. Raise the timeout well above processing time, add an idempotency key with a conditional write, and refund the duplicates.

</details>

**S128 (Day 10).** A Java Lambda behind API Gateway has 4-second p99 latency.

<details><summary>Answer</summary>

Cold starts. Enable SnapStart, initialise clients in the constructor, trim the Spring context, tune memory, and use provisioned concurrency for the hot path if needed.

</details>

**S129 (Day 10).** During a sale, unrelated functions started failing with throttling errors.

<details><summary>Answer</summary>

One function consumed the Region's concurrency. Set reserved concurrency for critical functions, cap the noisy one, and request a limit increase ahead of known events.

</details>

**S130 (Day 10).** The database hit its connection limit when traffic spiked.

<details><summary>Answer</summary>

Lambda scaled to hundreds of environments, each with a connection. Put RDS Proxy in front, cap reserved concurrency, or move that workload to containers with a pool.

</details>

**S131 (Day 10).** A report endpoint returns 504 after 29 seconds.

<details><summary>Answer</summary>

The integration timeout. Make it asynchronous: return 202 with a job id, generate the report from a queue, store it in S3, and give a presigned URL when done.

</details>

**S132 (Day 10).** One malformed message blocks a batch and keeps reappearing.

<details><summary>Answer</summary>

Use partial batch responses so only it is retried, add a DLQ with `maxReceiveCount` 3 to 5, and alarm on DLQ depth.

</details>

**S133 (Day 10).** The DLQ has 2,000 messages after a bug fix was deployed.

<details><summary>Answer</summary>

Check a sample to confirm the fix covers them, then redrive them to the source queue at a controlled rate; make sure handlers are idempotent first.

</details>

**S134 (Day 10).** A new consumer needs the same order events.

<details><summary>Answer</summary>

Publish to an SNS topic (or EventBridge) and subscribe a new queue with a filter; don't make the producer call another service.

</details>

**S135 (Day 10).** A file upload API fails for files over 10 MB.

<details><summary>Answer</summary>

API Gateway's payload limit. Return a presigned S3 PUT URL and process the file from an S3 event.

</details>

**S136 (Day 10).** Lambda costs grew past the cost of containers.

<details><summary>Answer</summary>

Traffic became steady and high. Compare at real volume, tune memory and duration, and consider moving the hot path to Fargate or EKS while keeping spiky parts on Lambda.

</details>

**S137 (Day 10).** Messages arrive out of order and break per-customer balances.

<details><summary>Answer</summary>

Standard queues don't promise order. Use a FIFO queue with the customer id as message group id, or make updates order-independent with versions.

</details>

**S138 (Day 10).** A scheduled Lambda sometimes runs twice.

<details><summary>Answer</summary>

Schedulers and retries can deliver more than once. Make the job idempotent (a run id with a conditional write) or use a lock with expiry.

</details>

**S139 (Day 10).** A client hammers the API and gets many 429s, then retries all at once.

<details><summary>Answer</summary>

Add exponential back-off with jitter in the client, a usage plan with per-key limits, and caching where possible.

</details>

**S140 (Day 10).** The team debates rewriting the Spring Boot orders API as Lambdas.

<details><summary>Answer</summary>

Measure traffic shape, latency needs, DB connections and team skills; typically keep the steady API on containers and use Lambda for event handlers, schedules and glue.

</details>

## Day 11 scenarios
> **In one line:** Infrastructure as Code with Terraform: situations from [Day 11](../day-11-infrastructure-as-code.md), answered with the steps from that note.
>
> **Picture:** an architect's drawing that no longer matches the house.

**S141 (Day 11).** A plan wants to destroy and recreate the production database.

<details><summary>Answer</summary>

Stop. Find the attribute marked "forces replacement" (engine version jump, identifier, subnet group). Change the approach (in-place upgrade, `ignore_changes`, a separate migration) and keep `prevent_destroy` and deletion protection on.

</details>

**S142 (Day 11).** Someone opened port 22 in the console; the plan wants to close it.

<details><summary>Answer</summary>

Apply the plan to revert, check CloudTrail for who and why, and remove console write access in production.

</details>

**S143 (Day 11).** Removing one user from a `count` list wants to recreate three users.

<details><summary>Answer</summary>

Switch to `for_each` keyed by name with `moved` blocks mapping old indexes to keys, then remove the user.

</details>

**S144 (Day 11).** An apply failed halfway with "Error acquiring the state lock".

<details><summary>Answer</summary>

Another run holds the lock. Wait for it or find it; only use `force-unlock` with the lock ID when you're sure nothing is running.

</details>

**S145 (Day 11).** A CI apply crashed and left a stale lock.

<details><summary>Answer</summary>

Confirm no process is running, `terraform force-unlock <id>`, then run a fresh plan before applying.

</details>

**S146 (Day 11).** The state file was accidentally overwritten with an old copy.

<details><summary>Answer</summary>

Restore the latest good version from the bucket's versioning, compare serials, then plan to confirm reality and state agree.

</details>

**S147 (Day 11).** A team created resources by hand last year and wants them managed.

<details><summary>Answer</summary>

Write resource blocks, add `import` blocks with their IDs (optionally generate config), plan until clean, then remove console access.

</details>

**S148 (Day 11).** The database password shows up in state.

<details><summary>Answer</summary>

State is sensitive anyway; restrict and encrypt it, and move to RDS-managed passwords in Secrets Manager or write-only arguments so the secret stops passing through Terraform.

</details>

**S149 (Day 11).** Plans take 15 minutes and lock everyone out.

<details><summary>Answer</summary>

The state is too big. Split into components (network, data, services) with separate states and pass values through outputs or data sources.

</details>

**S150 (Day 11).** A provider upgrade suddenly shows many changes.

<details><summary>Answer</summary>

Read the provider's upgrade guide, pin the previous version until resolved, upgrade in a branch and review the plan carefully.

</details>

**S151 (Day 11).** Dev and prod drifted apart in structure.

<details><summary>Answer</summary>

Use the same modules for both with different variables, and promote module versions from dev to prod.

</details>

**S152 (Day 11).** A replaced load balancer caused 3 minutes of downtime.

<details><summary>Answer</summary>

Default destroy-then-create order. Use `create_before_destroy` with `name_prefix`, and check which attributes force replacement before applying.

</details>

**S153 (Day 11).** A refactor renamed resources and the plan wants to destroy and recreate them.

<details><summary>Answer</summary>

Add `moved` blocks from old addresses to new ones; the plan should then show no changes.

</details>

**S154 (Day 11).** An engineer wants to apply from a laptop to fix production quickly.

<details><summary>Answer</summary>

Use the pipeline (it can run in minutes); if it's truly broken, use a documented break-glass role, record everything, and reconcile code afterwards.

</details>

## Day 12 scenarios
> **In one line:** Observability in the Cloud: situations from [Day 12](../day-12-observability.md), answered with the steps from that note.
>
> **Picture:** a car dashboard with too many warning lights, or none when it matters.

**S155 (Day 12).** Users say checkout is slow but the average latency looks fine.

<details><summary>Answer</summary>

Look at p95 and p99 from the histogram, split by endpoint and pod, then open slow traces to see which span dominates.

</details>

**S156 (Day 12).** The Prometheus server ran out of memory after a release.

<details><summary>Answer</summary>

A new label with unbounded values (user ID, full URL). Find the metric with the most series, remove or template the label, and add a cardinality limit in review.

</details>

**S157 (Day 12).** An alert fires 40 times a day and nobody looks any more.

<details><summary>Answer</summary>

Replace cause alerts with SLO burn-rate pages; turn the rest into dashboard panels or tickets; delete alerts nobody acts on.

</details>

**S158 (Day 12).** A trace stops at the orders service although payments was called through SQS.

<details><summary>Answer</summary>

Context isn't propagated through the queue. Inject trace context into message attributes on send and extract it on receive (OTel instrumentation for the SQS client does this).

</details>

**S159 (Day 12).** The log bill doubled.

<details><summary>Answer</summary>

Check top log groups and messages: DEBUG enabled, a noisy loop, health checks logged. Fix the source, sample repetitive logs, set retention, archive to S3.

</details>

**S160 (Day 12).** An incident review found a password in logs.

<details><summary>Answer</summary>

Rotate it, purge or restrict the logs, add scrubbing in the app and the Collector, and a test that fails on secrets in log output.

</details>

**S161 (Day 12).** The error rate graph dips to zero during deploys.

<details><summary>Answer</summary>

Counters reset on restart and the query uses raw values or `sum` before `rate`. Use `sum(rate(...))` and check recording rules.

</details>

**S162 (Day 12).** p99 shows exactly 1.0 s all the time.

<details><summary>Answer</summary>

The value sits in the `+Inf` bucket, so the estimate clamps to the largest finite bound. Add buckets above 1 s.

</details>

**S163 (Day 12).** Errors are visible in metrics but no matching traces exist.

<details><summary>Answer</summary>

Head sampling at 1% dropped them. Add tail sampling that keeps all error and slow traces.

</details>

**S164 (Day 12).** A slow memory leak causes restarts every two days.

<details><summary>Answer</summary>

Dashboard heap after GC and restart counts; alert as a ticket on rising trend; take a heap dump before the restart; fix the leak.

</details>

**S165 (Day 12).** Payments shows 99.95% success but the business says many checkouts fail.

<details><summary>Answer</summary>

The SLI measures the wrong thing (server responses only). Measure the user journey (client-side or end-to-end checkout success) and include timeouts.

</details>

**S166 (Day 12).** The team wants to switch tracing vendors.

<details><summary>Answer</summary>

If apps emit OTLP to a Collector, change the exporter in the Collector; if they use a vendor SDK, migrate to OTel first.

</details>

**S167 (Day 12).** Alerts fire for a whole hour after an incident is fixed.

<details><summary>Answer</summary>

The alert uses only a 1-hour window. Add the short window (5 minutes) so it stops once the error rate drops.

</details>

**S168 (Day 12).** A new service launches next week with no observability.

<details><summary>Answer</summary>

Add Actuator, Micrometer Prometheus registry, structured logs, the OTel agent, a golden-signals dashboard from a template, an SLO and burn-rate alerts before launch.

</details>

## Day 13 scenarios
> **In one line:** Cloud Cost, Security and Reliability: situations from [Day 13](../day-13-cost-security-reliability.md), answered with the steps from that note.
>
> **Picture:** a household bill, a lock and a spare key, all checked in one visit.

**S169 (Day 13).** The monthly bill jumped 40% with no traffic growth.

<details><summary>Answer</summary>

Group Cost Explorer by service and tag, find the line that grew (often NAT data, logs or a forgotten cluster), check Cost Anomaly Detection, fix the source and add a budget alert.

</details>

**S170 (Day 13).** NAT gateway charges are the third-largest line.

<details><summary>Answer</summary>

Check what goes through it; add a gateway endpoint for S3 and DynamoDB and interface endpoints for other heavy AWS services; keep image pulls in-Region (ECR with an endpoint).

</details>

**S171 (Day 13).** Finance asks which team spends what.

<details><summary>Answer</summary>

Enforce tags in Terraform and CI, activate them as cost allocation tags, report by tag monthly, and agree how shared costs are split.

</details>

**S172 (Day 13).** An access key was pushed to a public repo.

<details><summary>Answer</summary>

Deactivate the key immediately, check CloudTrail for its use, remove what was created, rotate dependent secrets, then replace keys with roles and add secret scanning to CI.

</details>

**S173 (Day 13).** A security audit found a role with `AdministratorAccess` on the app.

<details><summary>Answer</summary>

Generate a policy from its CloudTrail activity, replace it with that narrow policy, test in staging, and add an SCP or review gate against admin roles for workloads.

</details>

**S174 (Day 13).** The database is reachable from the internet.

<details><summary>Answer</summary>

Remove the 0.0.0.0/0 rule, allow only the app's security group, move the database to private subnets, check logs for access, rotate its password.

</details>

**S175 (Day 13).** After a short payments outage, the service stayed down for 20 minutes.

<details><summary>Answer</summary>

A retry storm: many clients retrying without jitter at several layers. Retry at one layer with backoff and jitter, add a breaker and load shedding.

</details>

**S176 (Day 13).** Threads are exhausted whenever the shipping API is slow.

<details><summary>Answer</summary>

Missing timeouts and no bulkhead. Add connect and read timeouts, a bulkhead for that client, and a fallback.

</details>

**S177 (Day 13).** The business wants zero data loss for orders.

<details><summary>Answer</summary>

RPO zero needs synchronous replication (for example Multi-AZ inside a Region); across Regions, replication is usually asynchronous, so discuss the cost and a small non-zero RPO honestly.

</details>

**S178 (Day 13).** A restore drill took 9 hours, but the RTO is 4.

<details><summary>Answer</summary>

Find the slow step (data size, manual steps), automate the rebuild with IaC, use faster restore options or a pilot light, and repeat the drill.

</details>

**S179 (Day 13).** Someone ran `DELETE` without a `WHERE` on production.

<details><summary>Answer</summary>

Replicas copied it, so restore to a point in time just before into a new instance, copy back the rows, then limit write access and require reviewed changes.

</details>

**S180 (Day 13).** Spot nodes keep disappearing and pods restart.

<details><summary>Answer</summary>

Expected: use several instance types and AZs, handle the two-minute notice by draining, set PodDisruptionBudgets, and keep critical stateful pods on on-demand nodes.

</details>

**S181 (Day 13).** A team wants a Savings Plan covering all current usage.

<details><summary>Answer</summary>

Show the hourly usage: commit only to the floor used most of the hours; the peak stays on-demand.

</details>

**S182 (Day 13).** Leadership asks "are we well architected?"

<details><summary>Answer</summary>

Run a Well-Architected review per workload, list high-risk issues across cost, security and reliability, and track fixes like any other backlog.

</details>

## Day 14 scenarios
> **In one line:** Deploying a Spring Boot Service End to End: situations from [Day 14](../day-14-spring-boot-end-to-end.md), answered with the steps from that note.
>
> **Picture:** opening day of a new shop: doors, tills, stock and staff all at once.

**S183 (Day 14).** Every deploy causes a burst of 502s.

<details><summary>Answer</summary>

No `preStop` sleep or graceful shutdown: add a 10 s `preStop` sleep, keep Spring's graceful timeout at 20 s, raise the grace period to 35 s, and check readiness gates new pods.

</details>

**S184 (Day 14).** Pods restart in a loop at startup after adding Flyway.

<details><summary>Answer</summary>

The migration takes longer than the liveness allows: add a startup probe with enough budget, and move long backfills out of startup migrations.

</details>

**S185 (Day 14).** Prod logs at INFO although `application-prod.yml` says WARN.

<details><summary>Answer</summary>

An env var `LOGGING_LEVEL_ROOT` in the Deployment overrides it; remove it or set it deliberately; check `/actuator/env`.

</details>

**S186 (Day 14).** Pods are OOMKilled under load but the heap looks fine.

<details><summary>Answer</summary>

Non-heap memory (threads, metaspace, direct buffers) exceeded the limit: lower `MaxRAMPercentage`, cap threads, or raise the memory limit.

</details>

**S187 (Day 14).** The database rejects connections when the HPA scales out.

<details><summary>Answer</summary>

Pods × pool exceeds the limit: shrink the pool, cap HPA max, or add RDS Proxy; recheck the budget including rollout surge.

</details>

**S188 (Day 14).** A release renamed a column and half the pods errored during rollout.

<details><summary>Answer</summary>

Roll back the code, restore the column (or add it back), and redo the change as expand and contract across releases.

</details>

**S189 (Day 14).** Someone hot-fixed prod with `kubectl edit` and Argo CD reverted it.

<details><summary>Answer</summary>

That's GitOps working: make the fix as a commit in the GitOps repo; turn on alerts for manual changes.

</details>

**S190 (Day 14).** CI suddenly can't push to ECR.

<details><summary>Answer</summary>

Check the OIDC role's trust policy (repository and branch conditions), the workflow's `id-token: write` permission, and the ECR policy; no static keys as a "quick fix".

</details>

**S191 (Day 14).** The image grew from 250 MB to 900 MB.

<details><summary>Answer</summary>

Someone switched to a JDK base or copied the fat jar into a single layer: restore the JRE base and layer extraction; check `.dockerignore`.

</details>

**S192 (Day 14).** Losing one AZ in a game day made p95 triple.

<details><summary>Answer</summary>

Not enough replicas to carry the load on two AZs, or the spread wasn't even: redo the capacity plan AZ-safe and enforce topology spread.

</details>

**S193 (Day 14).** A bad release reached 100% before anyone noticed.

<details><summary>Answer</summary>

Add a canary with automatic analysis on error rate and latency (Day 8), and page on fast burn rate.

</details>

**S194 (Day 14).** The service's bill doubled after launch.

<details><summary>Answer</summary>

Look by tag: DEBUG logging, traces not sampled, oversized pod requests leaving nodes half empty, or NAT traffic to AWS services; fix the biggest first.

</details>

**S195 (Day 14).** Secrets rotation broke the app at 3 a.m.

<details><summary>Answer</summary>

The app read the password only at startup: use rotation-aware clients (or restart on rotation), and test rotation in staging first.

</details>

**S196 (Day 14).** A team asks for a template for their next service.

<details><summary>Answer</summary>

Turn this walkthrough into a starter: a shared Spring Boot dependency, the Dockerfile, the Helm or Kustomize base, Terraform module, CI workflow, dashboards and alerts, so service 2 takes a day.

</details>

## Cross-day scenarios
> **In one line:** new situations that need ideas from several days at once, closer to real interviews and real incidents.
>
> **Picture:** a puzzle whose pieces come from different boxes.

**S197 (Days 1, 4, 7).** A pod restarts every few minutes with exit code 137 and no error in the logs.

<details><summary>Answer</summary>

137 is SIGKILL: check `kubectl describe` for OOMKilled; compare the JVM heap (`MaxRAMPercentage`) plus non-heap with the memory limit; set memory limit equal to the request and size from real use; if not OOM, a liveness probe or stop timeout is killing it.

</details>

**S198 (Days 3, 6, 9).** A new service can't reach the database from EKS, but works from a laptop over the VPN.

<details><summary>Answer</summary>

Walk the ladder: DNS from inside a pod, then TCP to 5432 (timeout means a security group or NACL, refused means nothing listening); allow the database's security group from the node or pod security group; check NetworkPolicies in the namespace.

</details>

**S199 (Days 2, 8, 11).** A pull request changes Terraform and the app code together; the plan shows the database will be replaced.

<details><summary>Answer</summary>

Stop: `-/+` on a database means data loss. Find the attribute forcing replacement, split the change, use a `moved` block or `ignore_changes` if it is a rename, and require a reviewed saved plan before any apply.

</details>

**S200 (Days 5, 8, 13).** A critical CVE is announced in the base image used by every service.

<details><summary>Answer</summary>

Find affected images from SBOMs, rebuild with the patched base through the pipeline (scan gate), roll out by priority with canaries, and add a scheduled weekly rebuild so base images never get old.

</details>

**S201 (Days 4, 7, 14).** Rolling deploys are slow: each pod takes 90 s to become ready.

<details><summary>Answer</summary>

Measure startup: class data sharing or AOT cache, lazy initialisation for non-critical beans, smaller images and pre-pulled layers; keep the startup probe budget; don't hide it by raising maxSurge alone, which costs nodes and connections.

</details>

**S202 (Days 6, 10, 12).** Orders placed through the API sometimes never reach the warehouse service, which consumes from SQS.

<details><summary>Answer</summary>

Trace an order ID end to end; check the DLQ and consumer errors; confirm the outbox or publish step can't silently fail after the database commit; make the consumer idempotent and alert on DLQ depth and queue age.

</details>

**S203 (Days 9, 11, 13).** An auditor asks who changed a security group last Tuesday and why.

<details><summary>Answer</summary>

CloudTrail shows the API call and principal; if it was Terraform from CI, the commit and pull request explain why; if it was a console change, revert through code and restrict console write access.

</details>

**S204 (Days 1, 3, 12).** Latency spikes every day at 02:00 for ten minutes.

<details><summary>Answer</summary>

Look for scheduled work: backups, cron jobs, log rotation, batch jobs, certificate renewal; correlate with node and database metrics at that time; move or throttle the job and add a dashboard annotation.

</details>

**S205 (Days 7, 12, 13).** The on-call engineer is paged five times a night for the same flapping alert.

<details><summary>Answer</summary>

Turn it into an SLO burn-rate alert or a ticket; fix the flapping cause (probe timeouts, HPA thrash); delete alerts nobody acts on, and review alert quality in the weekly ops meeting.

</details>

**S206 (Days 8, 13, 14).** A developer asks for production database access to debug an issue.

<details><summary>Answer</summary>

Offer safer paths first: logs, traces, a read replica or a masked copy; if needed, time-limited, read-only access through SSO with audit; never shared passwords.

</details>

**S207 (Days 2, 8, 14).** A release must be rolled back, but the GitOps repo has had two other commits since.

<details><summary>Answer</summary>

Revert only the tag-bump commit (not a reset), let Argo CD sync, confirm with `rollout status` and the dashboards; check that database migrations in the release were expand-only so the old version still works.

</details>

**S208 (Days 9, 10, 13).** The NAT gateway bill tripled after a new batch job started.

<details><summary>Answer</summary>

The job is probably downloading from S3 or pulling images through NAT; add an S3 gateway endpoint (and ECR interface endpoints if justified), keep transfers in-Region, and add the job's tags to the cost report.

</details>

**S209 (Days 6, 7, 11).** Someone ran `kubectl scale` to fix an incident and the HPA or Argo CD keeps undoing it.

<details><summary>Answer</summary>

Both are working as designed: change the HPA minimum or the manifest in Git; for emergencies, document a break-glass step that pauses auto-sync, and re-enable it after.

</details>

**S210 (Days 12, 13, 14).** Leadership wants one page that shows whether the platform is healthy, safe and affordable.

<details><summary>Answer</summary>

A dashboard per service with SLO and error budget, top security findings (critical CVEs, open ports, unused keys), and cost per business unit (cost per 1,000 orders), reviewed monthly with owners.

</details>

## Scorecard
> **In one line:** keep a tally per day so the revision plan knows where to send you.
>
> **Picture:** a chart on the fridge with a tick for every card you got right.

| Day | Scenarios | Tried | Right |
|---|---|---|---|
| 1 | 14 | | |
| 2 | 14 | | |
| 3 | 14 | | |
| 4 | 14 | | |
| 5 | 14 | | |
| 6 | 14 | | |
| 7 | 14 | | |
| 8 | 14 | | |
| 9 | 14 | | |
| 10 | 14 | | |
| 11 | 14 | | |
| 12 | 14 | | |
| 13 | 14 | | |
| 14 | 14 | | |
| Cross-day | 14 | | |

Any day where you get fewer than 10 of 14 right goes back into the [revision plan](revision-plan.md) as a priority day; copy the missed ones into [weak-spots.md](weak-spots.md).

---

**Next:** the [revision plan](revision-plan.md).
